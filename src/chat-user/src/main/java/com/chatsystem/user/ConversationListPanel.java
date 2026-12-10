package com.chatsystem.user;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Searchable middle column of conversation cards.
 * In authenticated mode, displays the signed-in user's real persisted 1-to-1 direct conversations
 * loaded from the TCP server (with a proper Vietnamese empty state when the account has no messages),
 * while preserving group-chat preview items under "Nhóm chat" and offline preview fixtures.
 */
final class ConversationListPanel extends JPanel {
    private static final String CARD_LIST = "LIST";
    private static final String CARD_EMPTY = "EMPTY";

    final JTextField search = Ui.input("Tìm cuộc trò chuyện...");
    final JList<ChatData.Conversation> list = new JList<>() {
        public boolean getScrollableTracksViewportWidth() { return true; }
    };
    final JLabel emptyTitleLabel = new JLabel("", SwingConstants.CENTER);
    final JLabel emptySubtitleLabel = new JLabel("", SwingConstants.CENTER);
    final JButton refreshButton;

    private final DefaultListModel<ChatData.Conversation> model = new DefaultListModel<>();
    private final List<ChatData.Conversation> conversations;
    private final List<ChatData.Conversation> groupConversations;
    private final boolean authenticatedDirectMode;
    private final Consumer<ChatData.Conversation> onSelect;
    private final CardLayout centerCards = new CardLayout();
    private final JPanel centerPanel = new JPanel(centerCards);
    private boolean groupsOnly;
    private boolean loading;
    private String loadError;
    private boolean showingEmptyState;
    private boolean suppressSelectionEvents;

    ConversationListPanel(Consumer<ChatData.Conversation> onSelect) {
        this(ChatData.CONVERSATIONS, false, List.of(), onSelect, null);
    }

    ConversationListPanel(List<ChatData.Conversation> initialConversations, Consumer<ChatData.Conversation> onSelect) {
        this(initialConversations, false, List.of(), onSelect, null);
    }

    ConversationListPanel(
            List<ChatData.Conversation> initialConversations,
            boolean authenticatedDirectMode,
            List<ChatData.Conversation> groupPreviewConversations,
            Consumer<ChatData.Conversation> onSelect,
            Runnable onRefresh
    ) {
        super(new BorderLayout(0, 14));
        this.authenticatedDirectMode = authenticatedDirectMode;
        if (authenticatedDirectMode) {
            this.conversations = new ArrayList<>(initialConversations == null ? List.of() : initialConversations);
            this.groupConversations = new ArrayList<>(groupPreviewConversations == null ? List.of() : groupPreviewConversations);
        } else {
            this.conversations = new ArrayList<>(
                    initialConversations == null || initialConversations.isEmpty()
                            ? ChatData.CONVERSATIONS
                            : initialConversations
            );
            this.groupConversations = new ArrayList<>();
        }
        this.onSelect = onSelect;
        setBackground(Ui.BG);
        setPreferredSize(new Dimension(295, 0));
        setMinimumSize(new Dimension(245, 0));

        JPanel heading = new JPanel(new BorderLayout(0, 12));
        heading.setOpaque(false);
        JPanel titleHeader = new JPanel(new BorderLayout(0, 4));
        titleHeader.setOpaque(false);
        JPanel titleBar = new JPanel(new BorderLayout(8, 0));
        titleBar.setOpaque(false);
        JLabel title = new JLabel("Trò chuyện");
        title.setFont(title.getFont().deriveFont(Font.BOLD, 24));
        titleBar.add(title, BorderLayout.CENTER);

        if (onRefresh != null) {
            refreshButton = new JButton("Làm mới");
            refreshButton.putClientProperty("JButton.minimumWidth", 0);
            refreshButton.setMargin(new Insets(4, 10, 4, 10));
            refreshButton.setPreferredSize(new Dimension(refreshButton.getPreferredSize().width + 12, 32));
            refreshButton.addActionListener(e -> onRefresh.run());
            JPanel btnWrap = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 2));
            btnWrap.setOpaque(false);
            btnWrap.add(refreshButton);
            titleBar.add(btnWrap, BorderLayout.EAST);
        } else {
            refreshButton = null;
        }

        JLabel subtitle = new JLabel(authenticatedDirectMode
                ? "Cuộc trò chuyện riêng từ máy chủ"
                : "Danh sách cuộc trò chuyện");
        subtitle.setForeground(Ui.MUTED);
        titleHeader.add(titleBar, BorderLayout.NORTH);
        titleHeader.add(subtitle, BorderLayout.SOUTH);

        heading.add(titleHeader, BorderLayout.NORTH);
        search.setPreferredSize(new Dimension(0, 44));
        heading.add(search, BorderLayout.SOUTH);
        add(heading, BorderLayout.NORTH);

        list.setModel(model);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setFixedCellHeight(96);
        list.setCellRenderer(new ConversationRenderer());
        list.addListSelectionListener(e -> {
            if (!suppressSelectionEvents && !e.getValueIsAdjusting() && list.getSelectedValue() != null) {
                onSelect.accept(list.getSelectedValue());
            }
        });

        JScrollPane scroll = new JScrollPane(list);
        scroll.setBorder(BorderFactory.createLineBorder(Ui.BORDER));
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);

        JPanel emptyPanel = buildEmptyStatePanel();
        centerPanel.setOpaque(false);
        centerPanel.add(scroll, CARD_LIST);
        centerPanel.add(emptyPanel, CARD_EMPTY);
        add(centerPanel, BorderLayout.CENTER);

        search.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { filter(false); }
            public void removeUpdate(DocumentEvent e) { filter(false); }
            public void changedUpdate(DocumentEvent e) { filter(false); }
        });
        filter(false);
    }

    private JPanel buildEmptyStatePanel() {
        JPanel card = new JPanel(new GridBagLayout());
        card.setBackground(Color.WHITE);
        card.setBorder(BorderFactory.createLineBorder(Ui.BORDER));

        JPanel stack = new JPanel();
        stack.setOpaque(false);
        stack.setLayout(new BoxLayout(stack, BoxLayout.Y_AXIS));
        stack.setBorder(BorderFactory.createEmptyBorder(24, 18, 24, 18));

        emptyTitleLabel.setFont(emptyTitleLabel.getFont().deriveFont(Font.BOLD, 15f));
        emptyTitleLabel.setForeground(Ui.TEXT);
        emptyTitleLabel.setAlignmentX(CENTER_ALIGNMENT);

        emptySubtitleLabel.setFont(emptySubtitleLabel.getFont().deriveFont(12.5f));
        emptySubtitleLabel.setForeground(Ui.MUTED);
        emptySubtitleLabel.setAlignmentX(CENTER_ALIGNMENT);

        stack.add(emptyTitleLabel);
        stack.add(Box.createVerticalStrut(8));
        stack.add(emptySubtitleLabel);
        card.add(stack);
        return card;
    }

    List<ChatData.Conversation> conversations() {
        return Collections.unmodifiableList(activeSourceList());
    }

    boolean isShowingEmptyState() {
        return showingEmptyState;
    }

    void setLoadingState() {
        this.loading = true;
        this.loadError = null;
        if (refreshButton != null) {
            refreshButton.setEnabled(false);
        }
        if (conversations.isEmpty() && !groupsOnly) {
            showEmptyCard(
                    "Đang tải cuộc trò chuyện...",
                    "Đang lấy danh sách tin nhắn riêng từ máy chủ TCP."
            );
        }
    }

    void setLoadError(String message) {
        this.loading = false;
        this.loadError = (message == null || message.isBlank())
                ? "Không thể kết nối máy chủ để tải danh sách cuộc trò chuyện."
                : message;
        if (refreshButton != null) {
            refreshButton.setEnabled(true);
        }
        filter(false);
    }

    /**
     * Replaces the authenticated user's direct-conversation list with the authoritative
     * server-loaded conversations (newest activity first). Preserves selection when possible,
     * or triggers {@code onSelect.accept(null)} when the list is empty.
     */
    void setDirectConversations(List<ChatData.Conversation> serverDirectConversations) {
        this.loading = false;
        this.loadError = null;
        if (refreshButton != null) {
            refreshButton.setEnabled(true);
        }
        List<ChatData.Conversation> preservedGroups = (authenticatedDirectMode && !groupConversations.isEmpty())
                ? List.copyOf(groupConversations)
                : conversations.stream().filter(ChatData.Conversation::group).toList();
        conversations.clear();
        if (serverDirectConversations != null) {
            java.util.LinkedHashMap<String, ChatData.Conversation> dedup = new java.util.LinkedHashMap<>();
            for (ChatData.Conversation c : serverDirectConversations) {
                if (c != null && c.username() != null && !c.username().isBlank()) {
                    dedup.putIfAbsent(c.username().toLowerCase(Locale.ROOT), c);
                }
            }
            conversations.addAll(dedup.values());
        }
        conversations.addAll(preservedGroups);
        filter(true);
    }

    /**
     * Inserts or updates one direct conversation card (deduplicated case-insensitively by
     * {@code username}) and selects it in the list. Reopening an already-present user never
     * creates a duplicate entry.
     */
    ChatData.Conversation upsertAndSelectDirectConversation(ChatData.Conversation incoming) {
        if (incoming == null || incoming.username() == null || incoming.username().isBlank()) {
            return null;
        }
        this.loading = false;
        this.loadError = null;
        if (refreshButton != null) {
            refreshButton.setEnabled(true);
        }
        String clean = incoming.username().strip().replace("@", "");
        ChatData.Conversation resolved = incoming;
        int existingIndex = -1;
        for (int i = 0; i < conversations.size(); i++) {
            ChatData.Conversation c = conversations.get(i);
            if (!c.group() && c.username().equalsIgnoreCase(clean)) {
                existingIndex = i;
                String preview = (incoming.preview() == null || incoming.preview().isBlank()
                        || "Chưa có tin nhắn".equals(incoming.preview()))
                        && c.preview() != null && !c.preview().isBlank()
                        ? c.preview()
                        : incoming.preview();
                String time = (incoming.time() == null || incoming.time().isBlank())
                        ? c.time()
                        : incoming.time();
                resolved = new ChatData.Conversation(
                        clean,
                        incoming.name(),
                        incoming.initials(),
                        incoming.color(),
                        preview,
                        time,
                        incoming.online(),
                        false,
                        false,
                        List.of()
                );
                conversations.set(i, resolved);
                break;
            }
        }
        if (existingIndex < 0) {
            conversations.add(0, resolved);
        }
        groupsOnly = false;
        if (!search.getText().isEmpty()) {
            search.setText("");
        }
        filter(false);
        suppressSelectionEvents = true;
        try {
            list.setSelectedValue(resolved, true);
        } finally {
            suppressSelectionEvents = false;
        }
        onSelect.accept(resolved);
        return resolved;
    }

    /**
     * Inserts or updates a direct conversation card when a live TCP message arrives, moving it
     * to the top without stealing selection from another active conversation (unless the list
     * was empty and {@code selectIfEmpty} is true). Never creates duplicate cards.
     */
    ChatData.Conversation upsertIncomingDirectConversation(ChatData.Conversation incoming, boolean selectIfEmpty) {
        if (incoming == null || incoming.username() == null || incoming.username().isBlank()) {
            return null;
        }
        this.loading = false;
        this.loadError = null;
        if (refreshButton != null) {
            refreshButton.setEnabled(true);
        }
        String clean = incoming.username().strip().replace("@", "");
        ChatData.Conversation previouslySelected = list.getSelectedValue();
        boolean hadNoSelection = previouslySelected == null;

        ChatData.Conversation resolved = incoming;
        int existingIndex = -1;
        for (int i = 0; i < conversations.size(); i++) {
            ChatData.Conversation c = conversations.get(i);
            if (!c.group() && c.username().equalsIgnoreCase(clean)) {
                existingIndex = i;
                String resolvedName = (incoming.name() != null && !incoming.name().isBlank()
                        && !incoming.name().equalsIgnoreCase(clean))
                        ? incoming.name()
                        : c.name();
                resolved = new ChatData.Conversation(
                        clean,
                        resolvedName,
                        DirectMessageTcpClient.DirectConversationPayload.deriveInitial(resolvedName, clean),
                        c.color(),
                        incoming.preview(),
                        (incoming.time() == null || incoming.time().isBlank()) ? c.time() : incoming.time(),
                        incoming.online() || c.online(),
                        false,
                        false,
                        List.of()
                );
                conversations.remove(i);
                conversations.add(0, resolved);
                break;
            }
        }
        if (existingIndex < 0) {
            conversations.add(0, resolved);
        }

        if (!groupsOnly) {
            filter(false);
            if (hadNoSelection && selectIfEmpty) {
                suppressSelectionEvents = true;
                try {
                    list.setSelectedValue(resolved, true);
                } finally {
                    suppressSelectionEvents = false;
                }
                onSelect.accept(resolved);
            }
        }
        return resolved;
    }

    String findDirectConversationName(String username) {
        if (username == null || username.isBlank()) {
            return null;
        }
        String clean = username.strip().replace("@", "");
        for (ChatData.Conversation c : conversations) {
            if (!c.group() && c.username().equalsIgnoreCase(clean)) {
                return c.name();
            }
        }
        return null;
    }

    /**
     * Ensures a direct conversation card exists for {@code username} (e.g. when starting a new
     * chat with a friend who has no prior persisted messages yet) and selects it.
     */
    ChatData.Conversation ensureDirectConversation(String username, String fullName) {
        if (username == null || username.isBlank()) {
            return null;
        }
        String clean = username.strip().replace("@", "");
        for (int i = 0; i < conversations.size(); i++) {
            ChatData.Conversation c = conversations.get(i);
            if (!c.group() && c.username().equalsIgnoreCase(clean)) {
                select(i);
                return c;
            }
        }
        String displayName = (fullName == null || fullName.isBlank()) ? clean : fullName.strip();
        ChatData.Conversation created = new ChatData.Conversation(
                clean,
                displayName,
                DirectMessageTcpClient.DirectConversationPayload.deriveInitial(displayName, clean),
                DirectMessageTcpClient.DirectConversationPayload.deriveAvatarColor(clean),
                "Chưa có tin nhắn",
                "",
                false,
                false,
                false,
                List.of()
        );
        conversations.add(0, created);
        groupsOnly = false;
        search.setText("");
        filter(true);
        list.setSelectedValue(created, true);
        return created;
    }

    void addConversations(List<ChatData.Conversation> added) {
        boolean changed = false;
        for (var conversation : added) {
            int index = -1;
            for (int i = 0; i < conversations.size(); i++) {
                if (conversations.get(i).username().equalsIgnoreCase(conversation.username())) {
                    index = i;
                    break;
                }
            }
            if (index < 0) {
                conversations.add(conversation);
                changed = true;
            } else if (!conversation.group()) {
                ChatData.Conversation prior = conversations.get(index);
                if (prior.online() != conversation.online() || !prior.name().equals(conversation.name())) {
                    conversations.set(index, new ChatData.Conversation(conversation.username(), conversation.name(),
                            conversation.initials(), conversation.color(), prior.preview(), prior.time(),
                            conversation.online(), false, false, List.of()));
                    changed = true;
                }
            }
        }
        if (changed) filter();
    }

    void replaceGroups(List<ChatData.Conversation> updated) {
        List<ChatData.Conversation> nextGroups = updated == null ? List.of() : updated;
        if (authenticatedDirectMode) {
            if (groupConversations.equals(nextGroups)
                    && conversations.stream().filter(ChatData.Conversation::group).toList().equals(nextGroups)) {
                return;
            }
            groupConversations.clear();
            groupConversations.addAll(nextGroups);
        } else if (conversations.stream().filter(ChatData.Conversation::group).toList().equals(nextGroups)) {
            return;
        }
        conversations.removeIf(ChatData.Conversation::group);
        conversations.addAll(nextGroups);
        filter(false);
    }

    private void filter() {
        filter(false);
    }

    void open(ChatData.Conversation conversation) {
        addConversations(List.of(conversation));
        groupsOnly = false;
        search.setText("");
        filter();
        for (int row = 0; row < model.size(); row++) {
            if (model.get(row).username().equalsIgnoreCase(conversation.username())) {
                list.setSelectedIndex(row);
                list.ensureIndexIsVisible(row);
                return;
            }
        }
    }

    void groupsOnly(boolean value) {
        if (groupsOnly == value && !loading) {
            return;
        }
        groupsOnly = value;
        filter(true);
    }

    void select(int index) {
        List<ChatData.Conversation> source = activeSourceList();
        if (index < 0 || index >= source.size()) {
            return;
        }
        if (!authenticatedDirectMode) {
            groupsOnly = false;
        }
        search.setText("");
        filter(false);
        ChatData.Conversation target = activeSourceList().get(index);
        list.setSelectedValue(target, true);
    }

    boolean selectByUsernameOrName(String cleanTarget) {
        if (cleanTarget == null || cleanTarget.isBlank()) {
            return false;
        }
        List<ChatData.Conversation> source = activeSourceList();
        for (int i = 0; i < source.size(); i++) {
            ChatData.Conversation c = source.get(i);
            if (c.username().equalsIgnoreCase(cleanTarget)
                    || c.name().toLowerCase(Locale.ROOT).contains(cleanTarget)) {
                select(i);
                return true;
            }
        }
        return false;
    }

    /** Updates the latest preview snippet and timestamp for a conversation card without losing selection. */
    void updatePreview(String conversationUsername, String preview, String time) {
        if (conversationUsername == null || conversationUsername.isBlank()) {
            return;
        }
        for (int i = 0; i < conversations.size(); i++) {
            ChatData.Conversation c = conversations.get(i);
            if (c.username().equalsIgnoreCase(conversationUsername)) {
                String nextPreview = preview == null ? c.preview() : preview;
                String nextTime = (time == null || time.isBlank()) ? c.time() : time;
                if (nextPreview.equals(c.preview()) && nextTime.equals(c.time()) && (!authenticatedDirectMode || i == 0)) {
                    return;
                }
                ChatData.Conversation updated = new ChatData.Conversation(
                        c.username(), c.name(), c.initials(), c.color(),
                        nextPreview, nextTime, c.online(), c.group(), c.encrypted(), c.groupMembers()
                );
                if (authenticatedDirectMode && !c.group() && i > 0) {
                    conversations.remove(i);
                    conversations.add(0, updated);
                    filter(false);
                    return;
                }
                conversations.set(i, updated);
                for (int m = 0; m < model.getSize(); m++) {
                    if (model.getElementAt(m).username().equalsIgnoreCase(conversationUsername)) {
                        model.setElementAt(updated, m);
                        break;
                    }
                }
                list.repaint();
                return;
            }
        }
    }

    private List<ChatData.Conversation> activeSourceList() {
        if (authenticatedDirectMode && groupsOnly) {
            return groupConversations;
        }
        return conversations;
    }

    private void filter(boolean notifyEmptyOrReselected) {
        ChatData.Conversation selected = list.getSelectedValue();
        String selectedUsername = selected != null ? selected.username() : null;
        String term = search.getText().strip().toLowerCase(Locale.ROOT);

        suppressSelectionEvents = true;
        ChatData.Conversation nextSelected = null;
        try {
            model.clear();
            List<ChatData.Conversation> source = activeSourceList();
            ChatData.Conversation toReselect = null;
            for (var c : source) {
                boolean groupFilterOk = authenticatedDirectMode || !groupsOnly || c.group();
                boolean searchOk = term.isEmpty()
                        || c.name().toLowerCase(Locale.ROOT).contains(term)
                        || c.username().toLowerCase(Locale.ROOT).contains(term);
                if (groupFilterOk && searchOk) {
                    model.addElement(c);
                    if (selectedUsername != null && c.username().equalsIgnoreCase(selectedUsername)) {
                        toReselect = c;
                    }
                }
            }
            if (toReselect != null) {
                list.setSelectedValue(toReselect, true);
                nextSelected = toReselect;
            } else if (!model.isEmpty()) {
                list.setSelectedIndex(0);
                nextSelected = model.getElementAt(0);
            } else {
                list.clearSelection();
            }
        } finally {
            suppressSelectionEvents = false;
        }

        if (model.isEmpty()) {
            if (loading && !groupsOnly) {
                showEmptyCard(
                        "Đang tải cuộc trò chuyện...",
                        "Đang lấy danh sách tin nhắn riêng từ máy chủ TCP."
                );
            } else if (loadError != null && !groupsOnly && conversations.isEmpty()) {
                showEmptyCard("Không thể tải danh sách", loadError);
            } else if (!term.isEmpty()) {
                showEmptyCard(
                        "Không tìm thấy cuộc trò chuyện",
                        "Thử tìm bằng tên hiển thị hoặc tên đăng nhập khác."
                );
            } else if (groupsOnly) {
                showEmptyCard(
                        "Chưa có nhóm chat nào",
                        "Nhấn + Tạo nhóm để tạo cuộc trò chuyện nhóm mới."
                );
            } else {
                showEmptyCard(
                        "Chưa có cuộc trò chuyện nào",
                        "Bạn chưa có tin nhắn riêng nào. Chọn một người bạn ở mục Bạn bè để bắt đầu trò chuyện."
                );
            }
            if (notifyEmptyOrReselected) {
                onSelect.accept(null);
            }
        } else {
            showingEmptyState = false;
            centerCards.show(centerPanel, CARD_LIST);
            if (notifyEmptyOrReselected && nextSelected != null) {
                onSelect.accept(nextSelected);
            } else if (nextSelected != null && (selected == null || !nextSelected.username().equalsIgnoreCase(selectedUsername))) {
                onSelect.accept(nextSelected);
            }
        }
    }

    private void showEmptyCard(String titleText, String subtitleText) {
        showingEmptyState = true;
        emptyTitleLabel.setText("<html><div style='text-align:center;width:210px;'>"
                + escapeHtml(titleText) + "</div></html>");
        emptySubtitleLabel.setText("<html><div style='text-align:center;width:210px;'>"
                + escapeHtml(subtitleText) + "</div></html>");
        centerCards.show(centerPanel, CARD_EMPTY);
        centerPanel.revalidate();
        centerPanel.repaint();
    }

    private static String escapeHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static final class ConversationRenderer extends JPanel implements ListCellRenderer<ChatData.Conversation> {
        private final JLabel avatar = new JLabel(), name = new JLabel(), preview = new JLabel();
        private final JLabel time = new JLabel(), status = new JLabel();
        ConversationRenderer() {
            super(new BorderLayout(12, 0));
            setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, Ui.BORDER),
                    BorderFactory.createEmptyBorder(16, 14, 16, 14)));
            add(avatar, BorderLayout.WEST);
            JPanel middle = new JPanel(new GridLayout(2, 1, 0, 8)); middle.setOpaque(false);
            name.setFont(name.getFont().deriveFont(Font.BOLD)); preview.setForeground(Ui.MUTED);
            middle.add(name); middle.add(preview); add(middle);
            JPanel right = new JPanel(new GridLayout(2, 1, 0, 8)); right.setOpaque(false);
            time.setFont(time.getFont().deriveFont(11f)); time.setForeground(Ui.MUTED);
            status.setFont(status.getFont().deriveFont(11f)); time.setHorizontalAlignment(SwingConstants.RIGHT);
            status.setHorizontalAlignment(SwingConstants.RIGHT); right.add(time); right.add(status); add(right, BorderLayout.EAST);
        }
        public Component getListCellRendererComponent(JList<? extends ChatData.Conversation> list,
                ChatData.Conversation value, int index, boolean selected, boolean focused) {
            setBackground(selected ? Ui.SOFT_BLUE : Color.WHITE);
            avatar.setIcon(new AvatarIcon(value.initials(), value.color(), 44));
            name.setText(value.name()); preview.setText(value.preview()); time.setText(value.time());
            status.setText(value.group() ? (value.encrypted() ? "E2EE" : "")
                    : value.online() ? "● Online" : "● Offline");
            status.setForeground(value.online() ? Ui.SUCCESS : Ui.MUTED);
            return this;
        }
    }
}
