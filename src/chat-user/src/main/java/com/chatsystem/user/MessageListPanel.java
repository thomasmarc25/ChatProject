package com.chatsystem.user;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Scrollable transcript with responsive left/right bubbles, multi-message selection,
 * in-memory hide/delete preview, search-result jump-to-context support, and
 * deduplicated live message loading from the TCP server for private conversations.
 */
final class MessageListPanel extends JScrollPane {
    record SearchHit(String peer, String name, ChatData.Message message) {}

    private final Transcript transcript = new Transcript();
    private List<ChatData.Conversation> availableConversations = ChatData.CONVERSATIONS;
    private ChatData.Conversation currentConversation = ChatData.CONVERSATIONS.get(0);
    private List<ChatData.Message> messages = List.of();
    private final Map<String, List<ChatData.Message>> liveMessagesByConversation = new HashMap<>();
    private final Map<String, Map<String, Long>> livePushSeqByConversation = new HashMap<>();
    private final AtomicLong livePushSequence = new AtomicLong(0);
    private final Set<String> selectedMessageIds = new LinkedHashSet<>();
    private final Map<String, Set<String>> hiddenByConversation = new HashMap<>();
    private final Map<String, JComponent> renderedRowsById = new LinkedHashMap<>();
    private String term = "";
    private String highlightedMessageId;
    private int visibleCount, lastWidth;
    private boolean global;
    private boolean authenticatedDirectMode;
    private String emptyConversationMessage = "Chưa có cuộc trò chuyện riêng nào. Hãy chọn một người bạn ở mục Bạn bè để bắt đầu nhắn tin.";
    private boolean liveOnly;
    private List<SearchHit> serverHits;
    private Runnable onSelectionChanged;
    private Consumer<ChatData.MessageTarget> onJumpToMessage;

    MessageListPanel() {
        setViewportView(transcript);
        setBorder(BorderFactory.createEmptyBorder());
        setHorizontalScrollBarPolicy(HORIZONTAL_SCROLLBAR_NEVER);
        getVerticalScrollBar().setUnitIncrement(20);
        getViewport().setBackground(Color.WHITE);
        getViewport().addComponentListener(new ComponentAdapter() {
            public void componentResized(ComponentEvent e) {
                int width = getViewport().getWidth();
                if (width > 0 && width != lastWidth) { lastWidth = width; render(); }
            }
        });
    }

    @Override public void doLayout() {
        super.doLayout();
        int width = getViewport().getWidth();
        if (width > 0 && width != lastWidth) {
            lastWidth = width;
            render();
        }
    }

    void setAuthenticatedDirectMode(boolean authenticatedDirectMode) {
        this.authenticatedDirectMode = authenticatedDirectMode;
    }

    void setAvailableConversations(List<ChatData.Conversation> conversations) {
        if (conversations != null) {
            this.availableConversations = List.copyOf(conversations);
        }
    }

    void showEmptyConversationState(String message) {
        this.currentConversation = null;
        this.messages = List.of();
        this.selectedMessageIds.clear();
        this.highlightedMessageId = null;
        if (message != null && !message.isBlank()) {
            this.emptyConversationMessage = message;
        }
        render();
        notifySelectionChanged();
    }

    void setOnSelectionChanged(Runnable listener) {
        this.onSelectionChanged = listener;
    }

    void setLiveOnly(boolean liveOnly) {
        this.liveOnly = liveOnly;
    }

    void setOnJumpToMessage(Consumer<ChatData.MessageTarget> listener) {
        this.onJumpToMessage = listener;
    }

    void conversation(ChatData.Conversation conversation) {
        this.currentConversation = conversation;
        this.messages = resolveMessages(conversation);
        this.selectedMessageIds.clear();
        this.highlightedMessageId = null;
        this.serverHits = null;
        render();
        notifySelectionChanged();
    }

    long currentLivePushSequence() {
        return livePushSequence.get();
    }

    /**
     * Replaces the conversation's transcript with authoritative messages fetched from PostgreSQL
     * via the TCP server, deduplicated by message ID so reopening never creates duplicates.
     */
    void setLiveMessages(String conversationUsername, List<ChatData.Message> fetched) {
        mergeLiveMessages(conversationUsername, fetched, Long.MAX_VALUE);
    }

    /**
     * Merges authoritative history fetched from PostgreSQL with any live TCP messages that arrived
     * while the fetch was in flight ({@code pushSeq > fetchStartSeq}), deduplicating strictly by
     * message ID so overlapping live delivery and history reloads never drop or duplicate rows.
     */
    void mergeLiveMessages(String conversationUsername, List<ChatData.Message> fetched, long fetchStartSeq) {
        if (conversationUsername == null || conversationUsername.isBlank()) {
            return;
        }
        String key = conversationUsername.toLowerCase(Locale.ROOT);
        Map<String, ChatData.Message> dedup = new LinkedHashMap<>();
        if (fetched != null) {
            for (ChatData.Message m : fetched) {
                if (m != null && m.id() != null) {
                    dedup.put(m.id(), m);
                }
            }
        }
        List<ChatData.Message> existing = liveMessagesByConversation.get(key);
        Map<String, Long> pushSeqs = livePushSeqByConversation.get(key);
        if (existing != null && pushSeqs != null && fetchStartSeq < Long.MAX_VALUE) {
            for (ChatData.Message m : existing) {
                if (m != null && m.id() != null && !dedup.containsKey(m.id())) {
                    Long seq = pushSeqs.get(m.id());
                    if (seq != null && seq > fetchStartSeq) {
                        dedup.put(m.id(), m);
                    }
                }
            }
        }
        List<ChatData.Message> cleanList = List.copyOf(dedup.values());
        List<ChatData.Message> previous = liveMessagesByConversation.put(key, cleanList);
        if (currentConversation != null && currentConversation.username().equalsIgnoreCase(conversationUsername)) {
            if (previous != null && messages.equals(cleanList)) return;
            this.messages = cleanList;
            List<String> ids = cleanList.stream().map(ChatData.Message::id).toList();
            this.selectedMessageIds.retainAll(ids);
            render();
            if (highlightedMessageId == null) scrollToBottom();
            else SwingUtilities.invokeLater(() -> scrollToMessage(highlightedMessageId));
            notifySelectionChanged();
        }
    }

    /**
     * Appends one newly persisted or live-pushed message (deduplicated by ID) without creating
     * duplicate rows even if the same message also arrives via history reload or RPC reply.
     */
    void appendLiveMessage(String conversationUsername, ChatData.Message message) {
        if (conversationUsername == null || conversationUsername.isBlank() || message == null || message.id() == null) {
            return;
        }
        String key = conversationUsername.toLowerCase(Locale.ROOT);
        long seq = livePushSequence.incrementAndGet();
        livePushSeqByConversation
                .computeIfAbsent(key, k -> new LinkedHashMap<>())
                .put(message.id(), seq);

        List<ChatData.Message> existing = liveMessagesByConversation.get(key);
        Map<String, ChatData.Message> dedup = new LinkedHashMap<>();
        boolean alreadyPresent = false;
        if (existing != null) {
            for (ChatData.Message m : existing) {
                if (m != null && m.id() != null) {
                    if (m.id().equals(message.id())) {
                        alreadyPresent = true;
                    }
                    dedup.put(m.id(), m);
                }
            }
        }
        dedup.put(message.id(), message);
        List<ChatData.Message> updated = List.copyOf(dedup.values());
        liveMessagesByConversation.put(key, updated);
        if (currentConversation != null && currentConversation.username().equalsIgnoreCase(conversationUsername)) {
            this.messages = updated;
            render();
            if (!alreadyPresent) {
                scrollToBottom();
            }
            notifySelectionChanged();
        }
    }

    boolean hasLiveMessages(String conversationUsername) {
        if (conversationUsername == null) return false;
        return liveMessagesByConversation.containsKey(conversationUsername.toLowerCase(Locale.ROOT));
    }

    List<ChatData.Message> currentMessages() {
        return Collections.unmodifiableList(messages);
    }

    /**
     * Returns the most relevant persisted message for spam-report evidence:
     * prefers a selected persisted message ({@code db-<id>}), otherwise falls back to
     * the most recent incoming persisted message in the active thread.
     */
    ChatData.Message latestEvidenceMessage() {
        if (!selectedMessageIds.isEmpty()) {
            ChatData.Message chosen = null;
            for (ChatData.Message m : messages) {
                if (m != null && m.id() != null && selectedMessageIds.contains(m.id()) && m.id().startsWith("db-")) {
                    chosen = m;
                }
            }
            if (chosen != null) {
                return chosen;
            }
        }
        for (int i = messages.size() - 1; i >= 0; i--) {
            ChatData.Message m = messages.get(i);
            if (m != null && !m.outgoing() && m.id() != null && m.id().startsWith("db-")) {
                return m;
            }
        }
        return null;
    }

    private List<ChatData.Message> resolveMessages(ChatData.Conversation conversation) {
        if (conversation == null) {
            return List.of();
        }
        List<ChatData.Message> live = liveMessagesByConversation.get(conversation.username().toLowerCase(Locale.ROOT));
        if (live != null) {
            return live;
        }
        if (liveOnly || (authenticatedDirectMode && !conversation.group())) {
            return List.of();
        }
        return ChatData.messages(conversation);
    }

    void filter(String query, boolean allHistory) {
        serverHits = null;
        term = query.strip().toLowerCase(Locale.ROOT);
        global = allHistory;
        selectedMessageIds.clear();
        highlightedMessageId = null;
        render();
        notifySelectionChanged();
    }

    void serverResults(List<SearchHit> hits, String query, boolean allHistory) {
        filter(query, allHistory);
        serverHits = List.copyOf(hits);
        render();
        scrollTop();
    }

    private void scrollTop() {
        SwingUtilities.invokeLater(() -> getVerticalScrollBar().setValue(0));
    }

    int visibleCount() { return visibleCount; }
    boolean hasSelection() { return !selectedMessageIds.isEmpty(); }
    int selectedCount() { return selectedMessageIds.size(); }
    Set<String> selectedMessageIds() { return Collections.unmodifiableSet(selectedMessageIds); }
    String highlightedMessageId() { return highlightedMessageId; }

    void toggleSelection(String messageId) {
        if (messageId == null || messageId.isBlank()) return;
        if (!selectedMessageIds.remove(messageId)) {
            selectedMessageIds.add(messageId);
        }
        render();
        notifySelectionChanged();
    }

    void clearSelection() {
        if (!selectedMessageIds.isEmpty()) {
            selectedMessageIds.clear();
            render();
            notifySelectionChanged();
        }
    }

    int hideSelectedMessages() {
        int count = selectedMessageIds.size();
        if (count == 0 || currentConversation == null) return 0;
        hiddenByConversation
                .computeIfAbsent(currentConversation.username(), k -> new LinkedHashSet<>())
                .addAll(selectedMessageIds);
        selectedMessageIds.clear();
        highlightedMessageId = null;
        render();
        notifySelectionChanged();
        return count;
    }

    void hideAllInCurrentConversation() {
        if (currentConversation == null) return;
        Set<String> hidden = hiddenByConversation.computeIfAbsent(currentConversation.username(), k -> new LinkedHashSet<>());
        for (ChatData.Message m : messages) {
            hidden.add(m.id());
        }
        selectedMessageIds.clear();
        highlightedMessageId = null;
        render();
        notifySelectionChanged();
    }

    void highlightAndScrollTo(String messageId) {
        this.highlightedMessageId = messageId;
        render();
        validate();
        scrollToMessage(messageId);
        SwingUtilities.invokeLater(() -> scrollToMessage(messageId));
    }

    void scrollToBottom() {
        SwingUtilities.invokeLater(() -> {
            JScrollBar bar = getVerticalScrollBar();
            if (bar != null) {
                bar.setValue(bar.getMaximum());
            }
        });
    }

    private void scrollToMessage(String messageId) {
        JComponent row = renderedRowsById.get(messageId);
        if (row == null) return;
        transcript.doLayout();
        validate();
        Rectangle bounds = row.getBounds();
        int pad = 64;
        Rectangle withContext = new Rectangle(
            bounds.x,
            Math.max(0, bounds.y - pad),
            bounds.width,
            bounds.height + pad * 2
        );
        transcript.scrollRectToVisible(withContext);
    }

    private boolean isHidden(String conversationUsername, String messageId) {
        Set<String> hidden = hiddenByConversation.get(conversationUsername);
        return hidden != null && hidden.contains(messageId);
    }

    private void notifySelectionChanged() {
        if (onSelectionChanged != null) {
            onSelectionChanged.run();
        }
    }

    private void render() {
        transcript.removeAll();
        renderedRowsById.clear();
        transcript.setBorder(BorderFactory.createEmptyBorder(18, 16, 16, 16));
        int available = Math.max(280, getViewport().getWidth());
        int bubbleWidth = Math.max(150, Math.min(440, (available - 90) * 65 / 100));
        boolean searchMode = !term.isEmpty();
        boolean isLive = currentConversation != null && hasLiveMessages(currentConversation.username());

        if (currentConversation == null && !global) {
            visibleCount = 0;
            JLabel empty = new JLabel(
                    "<html><div style='text-align:center;width:360px;'>"
                            + emptyConversationMessage.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                            + "</div></html>",
                    SwingConstants.CENTER
            );
            empty.setForeground(Ui.MUTED);
            empty.setFont(empty.getFont().deriveFont(14f));
            JPanel row = new JPanel(new FlowLayout(FlowLayout.CENTER));
            row.setOpaque(false);
            row.setBorder(BorderFactory.createEmptyBorder(48, 16, 16, 16));
            row.add(empty);
            append(row);
            transcript.revalidate();
            transcript.repaint();
            return;
        }

        JLabel day = new JLabel(
            global && searchMode ? "Kết quả trong toàn bộ lịch sử"
                : searchMode ? "Kết quả trong cuộc trò chuyện này"
                : isLive ? "Lịch sử trò chuyện từ máy chủ PostgreSQL"
                : (authenticatedDirectMode && currentConversation != null && !currentConversation.group())
                    ? "Trò chuyện riêng (PostgreSQL)"
                    : "Hôm nay"
        );
        day.setForeground(Ui.MUTED);
        day.setFont(day.getFont().deriveFont(12f));
        JPanel dateRow = new JPanel(new FlowLayout(FlowLayout.CENTER));
        dateRow.setOpaque(false);
        dateRow.add(day);
        append(dateRow);

        visibleCount = 0;
        if (serverHits != null) {
            for (SearchHit hit : serverHits) {
                addBubble(hit.message(), new ChatData.MessageTarget(hit.peer(), hit.message().id(), 0),
                        bubbleWidth, hit.name(), true);
                visibleCount++;
            }
        } else if (global) {
            for (var c : availableConversations) {
                List<ChatData.Message> convMsgs = resolveMessages(c);
                for (int i = 0; i < convMsgs.size(); i++) {
                    ChatData.Message m = convMsgs.get(i);
                    if (!isHidden(c.username(), m.id()) && matches(m)) {
                        ChatData.MessageTarget target = new ChatData.MessageTarget(c.username(), m.id(), i);
                        addBubble(m, target, bubbleWidth, c.name(), searchMode);
                        visibleCount++;
                    }
                }
            }
        } else if (currentConversation != null) {
            for (int i = 0; i < messages.size(); i++) {
                ChatData.Message m = messages.get(i);
                if (!isHidden(currentConversation.username(), m.id()) && matches(m)) {
                    ChatData.MessageTarget target = new ChatData.MessageTarget(currentConversation.username(), m.id(), i);
                    addBubble(m, target, bubbleWidth, null, searchMode);
                    visibleCount++;
                }
            }
        }
        if (visibleCount == 0) {
            JLabel empty = new JLabel(
                searchMode ? "Không tìm thấy tin nhắn phù hợp."
                    : "Chưa có tin nhắn hiển thị trong cuộc trò chuyện này."
            );
            empty.setForeground(Ui.MUTED);
            JPanel row = new JPanel(new FlowLayout(FlowLayout.CENTER));
            row.setOpaque(false);
            row.add(empty);
            append(row);
        }
        transcript.revalidate();
        transcript.repaint();
    }

    private boolean matches(ChatData.Message message) {
        return message.text().toLowerCase(Locale.ROOT).contains(term);
    }

    private void addBubble(
            ChatData.Message message,
            ChatData.MessageTarget target,
            int width,
            String sourceLabel,
            boolean searchMode
    ) {
        JPanel row = new JPanel(new BorderLayout());
        row.setOpaque(false);
        row.setBorder(BorderFactory.createEmptyBorder(10, 0, 6, 0));
        JPanel bubbleGroup = new JPanel(new BorderLayout(0, 5));
        bubbleGroup.setOpaque(false);

        if (sourceLabel != null) {
            JLabel label = new JLabel(sourceLabel);
            label.setForeground(Ui.MUTED);
            label.setFont(label.getFont().deriveFont(Font.BOLD, 12f));
            bubbleGroup.add(label, BorderLayout.NORTH);
        }

        boolean isSelected = !searchMode && selectedMessageIds.contains(message.id());
        boolean isHighlighted = !searchMode && message.id().equals(highlightedMessageId);
        Runnable selectHandler = searchMode ? null : () -> toggleSelection(message.id());
        Runnable jumpHandler = (searchMode && onJumpToMessage != null) ? () -> onJumpToMessage.accept(target) : null;

        MessageBubble bubble = new MessageBubble(
            message,
            width,
            isSelected,
            isHighlighted,
            selectHandler,
            jumpHandler,
            searchMode ? target : null
        );
        bubbleGroup.add(bubble, BorderLayout.CENTER);
        row.add(bubbleGroup, message.outgoing() ? BorderLayout.EAST : BorderLayout.WEST);
        append(row);
        if (!searchMode) {
            renderedRowsById.put(message.id(), row);
        }
    }

    private void append(JComponent component) {
        component.setAlignmentX(Component.LEFT_ALIGNMENT);
        component.setMaximumSize(new Dimension(Integer.MAX_VALUE, component.getPreferredSize().height));
        transcript.add(component);
    }

    private static final class Transcript extends JPanel implements Scrollable {
        Transcript() { setBackground(Color.WHITE); setLayout(new BoxLayout(this, BoxLayout.Y_AXIS)); }
        public Dimension getPreferredScrollableViewportSize() { return new Dimension(600, 500); }
        public int getScrollableUnitIncrement(Rectangle r, int orientation, int direction) { return 20; }
        public int getScrollableBlockIncrement(Rectangle r, int orientation, int direction) { return Math.max(20, r.height - 40); }
        public boolean getScrollableTracksViewportWidth() { return true; }
        public boolean getScrollableTracksViewportHeight() { return false; }
    }
}
