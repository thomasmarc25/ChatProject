package com.chatsystem.user;

import com.fasterxml.jackson.databind.JsonNode;
import javax.swing.*;
import java.awt.*;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Main Swing chat screen for authenticated private and group conversations.
 * The Version 1 preview still uses its original sample data.
 */
final class ChatPanel extends JPanel {
    private record PendingSend(String content, UUID requestId) {}

    static final String NON_ADMIN_REMOVE_TOOLTIP = "Chỉ quản trị viên nhóm mới có thể xóa thành viên";

    final MessageListPanel messages = new MessageListPanel();
    final JTextField search = Ui.input("Tìm nội dung tin nhắn...");
    final JComboBox<String> scope = new JComboBox<>(new String[]{"Cuộc trò chuyện này", "Toàn bộ lịch sử"});
    final JTextArea composer = new JTextArea(2, 20);
    final JButton sendButton;
    final JLabel sendStatusLabel = new JLabel(" ");
    final JLabel title = new JLabel(), status = new JLabel(), avatar = new JLabel();
    final JPanel searchBar = new JPanel(new BorderLayout(8, 0));
    final JLabel searchSummary = new JLabel();
    final JPanel selectionBar = new JPanel(new BorderLayout(8, 0));
    final JLabel selectionLabel = new JLabel();
    final JPanel selectionActions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
    final JButton hideSelectedBtn;
    final JButton clearSelectionBtn;
    final ConversationListPanel conversationList;
    final UserSessionProfile session;
    final DirectMessageTcpClient tcpClient;
    private final AtomicLong loadSequence = new AtomicLong(0);
    private final boolean live;
    private final GroupChatClient groupClient;
    private Runnable onGroupOpened = () -> {};
    private final Map<String, PendingSend> pendingSends = new HashMap<>();
    private boolean sending;
    private boolean groupHistoryLoading;
    private boolean directActivityWaiting;
    private long directRevision = -1;
    private long groupListSequence;
    private long openSequence;
    private long searchSequence;
    private boolean hiding;
    private List<MessageListPanel.SearchHit> searchHits = List.of();
    boolean showModalErrorOnSendFailure = true;
    ChatData.Conversation current;
    boolean group;

    ChatPanel() {
        this(UserSessionProfile.DEMO_USER, DirectMessageTcpClient.fromEnvironment());
    }

    ChatPanel(UserSessionProfile session) {
        this(session, DirectMessageTcpClient.fromEnvironment());
    }

    ChatPanel(UserSessionProfile session, DirectMessageTcpClient tcpClient) {
        super(new BorderLayout(12, 0));
        this.session = session != null ? session : UserSessionProfile.DEMO_USER;
        this.tcpClient = tcpClient != null ? tcpClient : DirectMessageTcpClient.fromEnvironment();
        live = this.tcpClient.isAuthenticated();
        groupClient = this.tcpClient.groups();
        List<ChatData.Conversation> userConversations = live ? List.of() : ChatData.conversationsFor(this.session.username());
        this.current = live ? new ChatData.Conversation("", "Chọn cuộc trò chuyện", "?", Ui.BLUE,
                "", "", false, false, false, List.of()) : userConversations.getFirst();
        messages.setLiveOnly(live);
        this.messages.setAvailableConversations(userConversations);

        setBorder(BorderFactory.createEmptyBorder(16, 16, 16, 16));
        setBackground(Ui.BG);

        JPanel conversation = new JPanel(new BorderLayout());
        conversation.setBackground(Color.WHITE);
        conversation.setBorder(BorderFactory.createLineBorder(Ui.BORDER));
        JPanel top = new JPanel(new BorderLayout());
        top.setBackground(Color.WHITE);
        JPanel header = new JPanel(new BorderLayout(14, 0));
        header.setOpaque(false);
        header.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, Ui.BORDER),
                BorderFactory.createEmptyBorder(18, 18, 18, 18)));
        header.add(avatar, BorderLayout.WEST);
        JPanel identity = new JPanel(new GridLayout(2, 1, 0, 5));
        identity.setOpaque(false);
        title.setFont(title.getFont().deriveFont(Font.BOLD, 19));
        status.setFont(status.getFont().deriveFont(12f));
        identity.add(title); identity.add(status); header.add(identity);

        JButton find = compact("Tìm tin", () -> showSearch(!searchBar.isVisible()));
        JButton create = compact("+ Tạo nhóm", () -> openCreateGroupDialog(""));
        JButton details = compact("Chi tiết", () -> {});
        details.addActionListener(e -> showDetails(details));
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        actions.setOpaque(false); actions.add(find); actions.add(create); actions.add(details);
        header.add(actions, BorderLayout.EAST);
        top.add(header, BorderLayout.NORTH);

        search.setColumns(12);
        searchBar.setBackground(Color.WHITE);
        searchBar.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        searchBar.add(search);
        JPanel searchActions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0)); searchActions.setOpaque(false);
        searchActions.add(scope); searchActions.add(compact("Tìm", this::searchMessages));
        searchBar.add(searchActions, BorderLayout.EAST);
        searchBar.setVisible(false);

        JPanel barsWrapper = new JPanel();
        barsWrapper.setLayout(new BoxLayout(barsWrapper, BoxLayout.Y_AXIS));
        barsWrapper.setOpaque(false);

        JPanel searchWrapper = new JPanel(new BorderLayout()); searchWrapper.setOpaque(false);
        searchWrapper.add(searchBar, BorderLayout.NORTH);
        searchSummary.setForeground(Ui.MUTED);
        searchSummary.setBorder(BorderFactory.createEmptyBorder(0, 14, 6, 14));
        searchSummary.setVisible(false);
        searchWrapper.add(searchSummary, BorderLayout.SOUTH);
        barsWrapper.add(searchWrapper);

        // Selection hint & multi-select status bar
        selectionBar.setBackground(Color.WHITE);
        selectionBar.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, 0, 1, 0, Ui.BORDER),
            BorderFactory.createEmptyBorder(6, 14, 6, 14)
        ));
        selectionLabel.setFont(selectionLabel.getFont().deriveFont(12f));
        hideSelectedBtn = compact("Ẩn/Xóa (0)", this::confirmHideSelectedMessages);
        clearSelectionBtn = compact("Bỏ chọn", messages::clearSelection);
        selectionActions.setOpaque(false);
        selectionActions.add(hideSelectedBtn);
        selectionActions.add(clearSelectionBtn);
        selectionBar.add(selectionLabel, BorderLayout.CENTER);
        selectionBar.add(selectionActions, BorderLayout.EAST);
        barsWrapper.add(selectionBar);

        top.add(barsWrapper, BorderLayout.CENTER);
        search.addActionListener(e -> searchMessages());
        conversation.add(top, BorderLayout.NORTH);
        conversation.add(messages);

        JPanel bottom = new JPanel(new BorderLayout(0, 6));
        bottom.setBackground(Color.WHITE);
        bottom.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, Ui.BORDER),
                BorderFactory.createEmptyBorder(10, 16, 14, 16)));

        sendStatusLabel.setFont(sendStatusLabel.getFont().deriveFont(12f));
        sendStatusLabel.setForeground(Ui.MUTED);
        sendStatusLabel.setVisible(false);
        bottom.add(sendStatusLabel, BorderLayout.NORTH);

        JPanel composerRow = new JPanel(new BorderLayout(10, 0));
        composerRow.setOpaque(false);
        composer.setLineWrap(true); composer.setWrapStyleWord(true);
        composer.setBorder(BorderFactory.createEmptyBorder(9, 10, 9, 10));
        composer.putClientProperty("JTextArea.placeholderText", "Nhập tin nhắn...");
        composer.getAccessibleContext().setAccessibleName("Soạn tin nhắn");
        composer.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.VK_ENTER && e.isControlDown()) {
                    e.consume();
                    handleSendButton();
                }
            }
        });
        JScrollPane input = new JScrollPane(composer);
        input.setBorder(BorderFactory.createLineBorder(Ui.BORDER));
        composerRow.add(input, BorderLayout.CENTER);

        sendButton = Ui.primaryButton("Gửi", this::handleSendButton);
        sendButton.setPreferredSize(new Dimension(66, 48));
        composerRow.add(sendButton, BorderLayout.EAST);
        bottom.add(composerRow, BorderLayout.CENTER);

        conversation.add(bottom, BorderLayout.SOUTH);

        messages.setOnSelectionChanged(this::updateSelectionBar);
        messages.setOnJumpToMessage(this::jumpToMessage);

        conversationList = new ConversationListPanel(userConversations, this::applyConversation);
        add(conversationList, BorderLayout.WEST);
        add(conversation);
        applyConversation(current);
        updateSelectionBar();
        if (live) {
            loadDirectPeers();
            refreshGroups(0);
            Timer groupRefresh = new Timer(3_000, event -> refreshGroups(0));
            addHierarchyListener(event -> {
                if ((event.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0) {
                    if (isShowing()) {
                        groupRefresh.start();
                        directRevision = -1;
                        waitForDirectActivity();
                    } else {
                        groupRefresh.stop();
                    }
                }
            });
        }
    }

    /**
     * Handles the "Gửi" button:
     * - For private conversations: sends the message over a regular TCP socket (JSON) to the
     *   Spring Boot server, clears the composer ONLY after PostgreSQL persistence succeeds,
     *   and preserves the draft text on failure so the user can retry.
     * - For group conversations: checks the current mode and encrypts on this device when enabled.
     */
    void handleSendButton() {
        if (sending || current == null || current.username().isEmpty()) return;
        if (!live) {
            Ui.demo(this);
            return;
        }
        String text = composer.getText() == null ? "" : composer.getText().strip();
        if (text.isEmpty()) {
            setSendStatus("Vui lòng nhập nội dung tin nhắn trước khi gửi.", Ui.DANGER);
            composer.requestFocusInWindow();
            return;
        }

        final ChatData.Conversation targetConversation = current;
        final String senderUsername = session.username();
        final String receiverUsername = targetConversation.username();
        PendingSend pending = pendingSends.compute(receiverUsername, (key, previous) ->
                previous != null && previous.content().equals(text) ? previous : new PendingSend(text, UUID.randomUUID()));

        sending = true;
        sendButton.setEnabled(false);
        setSendStatus("Đang gửi tin nhắn tới máy chủ (" + tcpClient.endpoint() + ")...", Ui.MUTED);
        if (group) {
            sendGroup(targetConversation, pending);
            return;
        }

        new SwingWorker<DirectMessageTcpClient.DirectMessagePayload, Void>() {
            @Override
            protected DirectMessageTcpClient.DirectMessagePayload doInBackground() throws Exception {
                return tcpClient.sendDirectMessage(receiverUsername, text, pending.requestId());
            }

            @Override
            protected void done() {
                finishSend();
                try {
                    DirectMessageTcpClient.DirectMessagePayload saved = get();
                    pendingSends.remove(receiverUsername);
                    ChatData.Message savedMsg = saved.toChatMessage(senderUsername);

                    // Clear composer ONLY after server save succeeds
                    if (current.username().equals(receiverUsername) && composer.getText().strip().equals(text)) {
                        composer.setText("");
                    }
                    boolean hadLive = messages.hasLiveMessages(receiverUsername);
                    messages.appendLiveMessage(receiverUsername, savedMsg);
                    conversationList.updatePreview(receiverUsername, savedMsg.text(), savedMsg.time());
                    setSendStatus("Đã gửi và lưu tin nhắn thành công lúc " + savedMsg.time() + " (ID #" + saved.id() + ").", Ui.SUCCESS);

                    if (!hadLive || current.username().equals(receiverUsername)) {
                        loadPrivateConversationHistory(targetConversation);
                    }
                    composer.requestFocusInWindow();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    setSendStatus("Gửi tin nhắn bị gián đoạn; nội dung vẫn được giữ nguyên.", Ui.DANGER);
                } catch (ExecutionException ex) {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    String reason = cause.getMessage() != null && !cause.getMessage().isBlank()
                            ? cause.getMessage()
                            : "Không thể gửi tin nhắn lên máy chủ.";
                    // Keep unsent text in composer so user can retry
                    setSendStatus("Gửi thất bại (đã giữ nguyên nội dung): " + reason, Ui.DANGER);
                    if (showModalErrorOnSendFailure) {
                        JOptionPane.showMessageDialog(
                                ChatPanel.this,
                                "Không thể gửi tin nhắn riêng tới " + targetConversation.name() + ":\n"
                                        + reason + "\n\nNội dung trong ô nhập vẫn được giữ nguyên để bạn thử gửi lại.",
                                "Lỗi gửi tin nhắn",
                                JOptionPane.ERROR_MESSAGE
                        );
                    }
                    composer.requestFocusInWindow();
                }
            }
        }.execute();
    }

    private void finishSend() {
        sending = false;
        sendButton.setEnabled(true);
    }

    private void sendGroup(ChatData.Conversation conversation, PendingSend pending) {
        long id = GroupChatClient.groupId(conversation);
        runNetwork(() -> {
            groupClient.send(id, pending.content(), pending.requestId());
            return null;
        }, ignored -> {
            finishSend();
            pendingSends.remove(conversation.username());
            if (current.username().equals(conversation.username())) {
                if (composer.getText().strip().equals(pending.content())) composer.setText("");
                setSendStatus("Đã gửi tin nhắn nhóm.", Ui.SUCCESS);
                loadGroupHistory(conversation);
            }
        }, error -> {
            finishSend();
            setSendStatus(error, Ui.DANGER);
        });
    }

    /**
     * Loads the persisted 1-to-1 conversation history from PostgreSQL via TCP + JSON.
     * Deduplicates by message ID in {@link MessageListPanel#setLiveMessages}.
     */
    void loadPrivateConversationHistory(ChatData.Conversation conversation) {
        if (!live || conversation == null || conversation.group() || conversation.username().isEmpty()) {
            return;
        }
        final long requestId = loadSequence.incrementAndGet();
        final String viewerUsername = session.username();
        final String peerUsername = conversation.username();

        new SwingWorker<List<DirectMessageTcpClient.DirectMessagePayload>, Void>() {
            @Override
            protected List<DirectMessageTcpClient.DirectMessagePayload> doInBackground() throws Exception {
                return tcpClient.fetchDirectMessages(peerUsername);
            }

            @Override
            protected void done() {
                if (requestId != loadSequence.get() || current == null || !current.username().equalsIgnoreCase(peerUsername)) {
                    return;
                }
                try {
                    List<DirectMessageTcpClient.DirectMessagePayload> payloads = get();
                    List<ChatData.Message> mapped = new ArrayList<>(payloads.size());
                    for (DirectMessageTcpClient.DirectMessagePayload payload : payloads) {
                        mapped.add(payload.toChatMessage(viewerUsername));
                    }
                    messages.setLiveMessages(peerUsername, mapped);
                    if (!mapped.isEmpty()) {
                        ChatData.Message latest = mapped.get(mapped.size() - 1);
                        conversationList.updatePreview(peerUsername, latest.text(), latest.time());
                    }
                } catch (ExecutionException ex) {
                    setSendStatus(ex.getCause().getMessage(), Ui.DANGER);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }
        }.execute();
    }

    private void setSendStatus(String message, Color color) {
        if (message == null || message.isBlank()) {
            sendStatusLabel.setText(" ");
            sendStatusLabel.setVisible(false);
        } else {
            sendStatusLabel.setText(message);
            sendStatusLabel.setForeground(color);
            sendStatusLabel.setVisible(true);
        }
        revalidate();
        repaint();
    }

    private JButton compact(String text, Runnable action) {
        JButton b = new JButton(text);
        b.addActionListener(e -> action.run());
        b.putClientProperty("JButton.minimumWidth", 0);
        b.setMargin(new Insets(4, 10, 4, 10));
        b.setPreferredSize(new Dimension(b.getPreferredSize().width + 16, 32));
        return b;
    }

    private void updateSelectionBar() {
        int count = messages.selectedCount();
        if (count == 0) {
            selectionBar.setBackground(Color.WHITE);
            selectionLabel.setForeground(Ui.MUTED);
            selectionLabel.setFont(selectionLabel.getFont().deriveFont(Font.PLAIN, 12f));
            selectionLabel.setText("Nhấp vào một hoặc nhiều tin nhắn để chọn.");
            selectionActions.setVisible(false);
        } else {
            selectionBar.setBackground(Ui.SOFT_BLUE);
            selectionLabel.setForeground(Ui.BLUE);
            selectionLabel.setFont(selectionLabel.getFont().deriveFont(Font.BOLD, 12f));
            selectionLabel.setText("Đã chọn " + count + " tin nhắn trong cuộc trò chuyện hiện tại");
            hideSelectedBtn.setText("Ẩn/Xóa (" + count + ")");
            hideSelectedBtn.setPreferredSize(null);
            selectionActions.setVisible(true);
        }
        selectionBar.revalidate();
        selectionBar.repaint();
    }

    @Override public void doLayout() {
        int width = getWidth() < 1050 ? 255 : 295;
        if (conversationList.getPreferredSize().width != width)
            conversationList.setPreferredSize(new Dimension(width, 0));
        super.doLayout();
    }

    void selectThread(int index) {
        // Stable indices for UI capture: personal (0), group (1), encrypted group (5).
        conversationList.select(index == 2 ? 5 : index);
    }

    void selectConversationByTarget(String usernameOrName) {
        if (usernameOrName == null || usernameOrName.isBlank()) return;
        String clean = usernameOrName.strip().replace("@", "").toLowerCase(Locale.ROOT);
        if (!live) {
            conversationList.selectByUsernameOrName(clean);
            return;
        }
        long sequence = ++openSequence;
        new SwingWorker<ChatData.Conversation, Void>() {
            @Override protected ChatData.Conversation doInBackground() throws Exception {
                return directConversation(tcpClient.request("OPEN_DIRECT", Map.of("peerUsername", clean)).path("person"));
            }
            @Override protected void done() {
                if (sequence != openSequence) return;
                try {
                    var conversation = get();
                    conversationList.open(conversation);
                } catch (ExecutionException ex) {
                    setSendStatus(ex.getCause().getMessage(), Ui.DANGER);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }
        }.execute();
    }

    private static ChatData.Conversation directConversation(JsonNode person) {
        String username = person.path("username").asText();
        String fullName = person.path("fullName").asText();
        return new ChatData.Conversation(username, fullName, username.substring(0, 1).toUpperCase(Locale.ROOT),
                Ui.BLUE, "", "", person.path("online").asBoolean(), false, false, List.of());
    }

    private void waitForDirectActivity() {
        if (directActivityWaiting || !isShowing()) return;
        directActivityWaiting = true;
        long previous = directRevision;
        runNetwork(() -> tcpClient.request("WAIT_DIRECT_ACTIVITY", Map.of("revision", previous))
                .path("revision").asLong(), revision -> {
            directActivityWaiting = false;
            if (!isShowing()) return;
            boolean changed = directRevision != revision;
            directRevision = revision;
            loadDirectPeers();
            if (changed && !group) loadPrivateConversationHistory(current);
            waitForDirectActivity();
        }, error -> {
            directActivityWaiting = false;
            if (!isShowing()) return;
            setSendStatus(error, Ui.DANGER);
            Timer retry = new Timer(2_000, event -> waitForDirectActivity());
            retry.setRepeats(false);
            retry.start();
        });
    }

    private void loadDirectPeers() {
        new SwingWorker<List<ChatData.Conversation>, Void>() {
            @Override protected List<ChatData.Conversation> doInBackground() throws Exception {
                List<ChatData.Conversation> peers = new ArrayList<>();
                for (var person : tcpClient.request("LIST_DIRECT_PEERS", Map.of()).path("people")) {
                    peers.add(directConversation(person));
                }
                return peers;
            }
            @Override protected void done() {
                try {
                    var peers = get();
                    conversationList.addConversations(peers);
                    if (!group) {
                        peers.stream().filter(peer -> peer.username().equalsIgnoreCase(current.username()))
                                .findFirst().ifPresent(peer -> {
                                    current = peer;
                                    updateConversationHeader();
                                });
                    }
                } catch (ExecutionException ex) {
                    setSendStatus(ex.getCause().getMessage(), Ui.DANGER);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }
        }.execute();
    }

    void showGroups() {
        conversationList.groupsOnly(true);
        if (live) refreshGroups(0);
    }

    void refreshGroups(long openGroup) {
        if (!live) return;
        long sequence = ++groupListSequence;
        runNetwork(groupClient::list, groups -> {
            if (sequence != groupListSequence && openGroup == 0) return;
            conversationList.replaceGroups(groups);
            if (openGroup > 0) {
                groups.stream().filter(c -> GroupChatClient.groupId(c) == openGroup).findFirst()
                        .ifPresent(conversation -> {
                            conversationList.open(conversation);
                            onGroupOpened.run();
                        });
            }
            if (group) {
                if (groups.stream().anyMatch(c -> c.username().equals(current.username()))) {
                    loadGroupHistory(current);
                } else {
                    applyConversation(new ChatData.Conversation("", "Chọn cuộc trò chuyện", "?", Ui.BLUE,
                            "", "", false, false, false, List.of()));
                    setSendStatus("Bạn không còn là thành viên của nhóm.", Ui.MUTED);
                }
            }
        }, error -> {
            if (sequence == groupListSequence) setSendStatus(error, Ui.DANGER);
        });
    }

    void setOnGroupOpened(Runnable action) {
        onGroupOpened = action;
    }

    private void loadGroupHistory(ChatData.Conversation conversation) {
        if (groupHistoryLoading) return;
        groupHistoryLoading = true;
        runNetwork(() -> groupClient.history(GroupChatClient.groupId(conversation)), snapshot -> {
            groupHistoryLoading = false;
            if (!current.username().equals(conversation.username())) return;
            current = snapshot.conversation();
            updateConversationHeader();
            messages.setLiveMessages(current.username(), snapshot.messages());
        }, error -> {
            groupHistoryLoading = false;
            if (current.username().equals(conversation.username())) setSendStatus(error, Ui.DANGER);
        });
    }

    private void applyConversation(ChatData.Conversation conversation) {
        boolean sameThread = conversation != null
                && current != null
                && conversation.username().equalsIgnoreCase(current.username())
                && conversation.name().equals(title.getText());
        if (sameThread) {
            if (!conversation.group()) {
                loadPrivateConversationHistory(conversation);
            }
            return;
        }
        current = conversation; group = conversation.group();
        searchSequence++;
        updateConversationHeader();
        search.setText(""); searchSummary.setVisible(false);
        setSendStatus("", Ui.MUTED);
        messages.filter("", false); messages.conversation(conversation);
        if (live && group) {
            loadGroupHistory(conversation);
        } else if (!group) {
            loadPrivateConversationHistory(conversation);
        }
    }

    private void updateConversationHeader() {
        title.setText(current.name());
        avatar.setIcon(new AvatarIcon(current.initials(), current.color(), 46));
        status.setText(group ? (current.encrypted() ? "E2EE · " : "") + current.members().size() + " thành viên"
                : current.username().isEmpty() ? " " : current.online() ? "● Đang hoạt động" : "● Ngoại tuyến");
        status.setForeground(current.online() ? Ui.SUCCESS : Ui.MUTED);
    }

    void showSearch(boolean visible) {
        searchBar.setVisible(visible);
        if (visible) search.requestFocusInWindow();
        else { searchSequence++; search.setText(""); messages.filter("", false); searchSummary.setVisible(false); }
        revalidate(); repaint();
    }

    void searchMessages() {
        if (live) {
            searchHistory();
            return;
        }
        messages.filter(search.getText(), scope.getSelectedIndex() == 1);
        searchSummary.setText(messages.visibleCount() + " kết quả trong " +
                (scope.getSelectedIndex() == 1 ? "toàn bộ lịch sử" : "cuộc trò chuyện này")
                + (messages.visibleCount() > 0 ? " — Nhấn \"Đi tới tin nhắn\" để mở ngữ cảnh gốc" : ""));
        searchSummary.setVisible(true);
        revalidate();
    }

    private void searchHistory() {
        long sequence = ++searchSequence;
        String query = search.getText().strip();
        boolean all = scope.getSelectedIndex() == 1;
        String peer = current.username();
        searchSummary.setVisible(true);
        if (query.isEmpty() || (!all && (peer.isEmpty() || group))) {
            messages.filter("", false);
            searchSummary.setText(query.isEmpty() ? "Nhập từ khóa tìm tin nhắn." : "Chọn một cuộc trò chuyện riêng.");
            return;
        }
        searchSummary.setText("Đang tìm trong lịch sử…");
        runNetwork(() -> tcpClient.request("SEARCH_DIRECT_MESSAGES",
                Map.of("query", query, "allHistory", all, "peerUsername", peer)), result -> {
            if (sequence != searchSequence || !query.equals(search.getText().strip())
                    || all != (scope.getSelectedIndex() == 1)) return;
            List<MessageListPanel.SearchHit> hits = new ArrayList<>();
            for (JsonNode hit : result.path("hits")) {
                hits.add(new MessageListPanel.SearchHit(hit.path("peerUsername").asText(),
                        hit.path("peerFullName").asText(),
                        DirectMessageTcpClient.parsePayload(hit.path("message")).toChatMessage(session.username())));
            }
            searchHits = List.copyOf(hits);
            messages.serverResults(searchHits, query, all);
            searchSummary.setText(hits.size() + " kết quả" + (hits.isEmpty() ? "" : " · Đi tới tin nhắn để xem ngữ cảnh"));
        }, error -> {
            if (sequence == searchSequence) searchSummary.setText(error);
        });
    }

    /**
     * Jumps to an exact search result occurrence: opens its source conversation,
     * restores the full transcript, scrolls to the exact message, and highlights it in context.
     */
    void jumpToMessage(ChatData.MessageTarget target) {
        if (target == null) return;
        if (live) {
            var hit = searchHits.stream().filter(row -> row.peer().equals(target.conversationUsername())
                    && row.message().id().equals(target.messageId())).findFirst();
            if (hit.isEmpty()) return;
            showSearch(false);
            String peer = hit.get().peer();
            if (!current.username().equalsIgnoreCase(peer)) {
                conversationList.open(new ChatData.Conversation(peer, hit.get().name(),
                        peer.substring(0, 1).toUpperCase(Locale.ROOT), Ui.BLUE, "", "", false,
                        false, false, List.of()));
            }
            messages.highlightAndScrollTo(target.messageId());
            loadPrivateConversationHistory(current);
            return;
        }
        search.setText("");
        searchBar.setVisible(false);
        searchSummary.setVisible(false);

        if (!current.username().equalsIgnoreCase(target.conversationUsername())) {
            conversationList.groupsOnly(false);
            selectConversationByTarget(target.conversationUsername());
        }
        messages.filter("", false);
        messages.highlightAndScrollTo(target.messageId());
        revalidate();
        repaint();
    }

    private void showDetails(JButton anchor) {
        JPopupMenu menu = new JPopupMenu();
        if (group) item(menu, "Quản lý nhóm / Thành viên / Mã hóa", () -> openDialog("group"));
        else item(menu, "Thông tin người dùng", () -> JOptionPane.showMessageDialog(this,
                current.name() + " (@" + current.username() + ")\n"
                + (current.online() ? "Đang hoạt động" : "Ngoại tuyến")
                + "\nTin nhắn riêng kết nối máy chủ TCP tại " + tcpClient.endpoint() + "."));
        menu.addSeparator();
        item(menu, "Gợi ý soạn tin bằng LLM", () -> openDialog("llm"));
        int selCount = messages.selectedCount();
        String hideLabel = selCount > 0 ? "Xóa / ẩn " + selCount + " tin đã chọn" : "Xóa / ẩn tin đã chọn";
        if (!live || (!group && !current.username().isEmpty())) {
            item(menu, hideLabel, this::confirmHideSelectedMessages);
            item(menu, "Xóa lịch sử trò chuyện", this::confirmClearHistory);
        }
        if (!live || (!group && !current.username().isEmpty())) {
            item(menu, "Báo cáo spam", () -> openDialog("spam"));
        }
        menu.show(anchor, 0, anchor.getHeight());
    }

    private void item(JPopupMenu menu, String name, Runnable action) {
        JMenuItem item = new JMenuItem(name); item.addActionListener(e -> action.run()); menu.add(item);
    }

    JDialog createDialog(String type) {
        return createDialog(type, "");
    }

    JDialog createGroupDialog(String initialMemberUsername) {
        return createDialog("create", initialMemberUsername);
    }

    JDialog createDialog(String type, String initialMemberUsername) {
        if (live && type.equals("create")) return new GroupDialogs(this, groupClient).create(initialMemberUsername);
        if (live && type.equals("group") && group) return new GroupDialogs(this, groupClient).manage(GroupChatClient.groupId(current));
        Window owner = SwingUtilities.getWindowAncestor(this);
        JDialog d = new JDialog(owner, switch (type) {
            case "llm" -> "Trợ lý soạn tin";
            case "spam" -> "Báo cáo spam";
            case "create" -> "Tạo nhóm chat";
            default -> "Quản lý nhóm chat";
        }, Dialog.ModalityType.APPLICATION_MODAL);
        JPanel p = Ui.form();
        if (type.equals("llm") && live) {
            composeWithLlm(d, p);
        } else if (type.equals("llm")) {
            JTextArea request = new JTextArea("Viết lời nhắc họp nhóm lịch sự vào 14 giờ ngày mai.", 3, 32);
            request.setLineWrap(true); request.setWrapStyleWord(true);
            JTextArea suggestion = new JTextArea("Chào cả nhóm, mình hẹn mọi người họp lúc 14 giờ ngày mai để kiểm tra giao diện nhé!", 4, 32);
            suggestion.setLineWrap(true); suggestion.setWrapStyleWord(true);
            Ui.field(p, 0, "Yêu cầu", new JScrollPane(request));
            Ui.field(p, 1, "", Ui.button("Xem gợi ý mẫu", () -> suggestion.setText("Chào cả nhóm, mình hẹn mọi người họp lúc 14 giờ ngày mai để kiểm tra giao diện nhé!")));
            Ui.field(p, 2, "Gợi ý (có thể sửa)", new JScrollPane(suggestion));
            Ui.field(p, 3, "", Ui.button("Đưa vào ô soạn tin", () -> { composer.setText(suggestion.getText()); d.dispose(); }));
            Ui.field(p, 4, "Lưu ý", new JLabel("Mẫu tĩnh; chưa kết nối LLM, không gửi dữ liệu."));
        } else if (type.equals("spam") && live) {
            composeSpamReport(d, p);
        } else if (type.equals("spam")) {
            boolean isSampleSpamThread = ChatData.SAMPLE_SPAM_REPORTED_USERNAME.equals(current.username());
            Ui.field(p, 0, "Người báo cáo", new JLabel(session.displayLabel()));
            Ui.field(p, 1, "Người bị báo cáo", new JLabel(current.name() + " (@" + current.username() + ")"));
            JComboBox<String> reasonBox = new JComboBox<>(new String[]{"Tin nhắn quảng cáo", "Lừa đảo", "Quấy rối", "Khác"});
            if (isSampleSpamThread) reasonBox.setSelectedItem("Lừa đảo");
            Ui.field(p, 2, "Lý do", reasonBox);
            JTextArea desc = new JTextArea(4, 30);
            desc.setLineWrap(true); desc.setWrapStyleWord(true);
            if (isSampleSpamThread) {
                desc.setText(ChatData.SAMPLE_SPAM_REASON + "\nBản chụp tin nhắn mẫu: \"" + ChatData.SAMPLE_SPAM_SNAPSHOT + "\"");
            }
            Ui.field(p, 3, "Mô tả & Bản chụp", new JScrollPane(desc));
            Ui.field(p, 4, "", Ui.primaryButton("Gửi báo cáo", () -> Ui.demo(d)));
        } else {
            boolean createMode = type.equals("create");
            JTextField name = Ui.input("Tên nhóm");
            name.setText(createMode ? "" : current.name());
            Ui.field(p, 0, "Tên nhóm", name);

            String[] memberItems = buildGroupMemberItems(createMode, initialMemberUsername);
            JList<String> members = new JList<>(memberItems);
            members.setVisibleRowCount(Math.min(5, memberItems.length));
            if (memberItems.length > 0) members.setSelectedIndex(0);
            Ui.field(p, 1, "Thành viên hiện tại", new JScrollPane(members));

            // Determine active account's role strictly inside this group (system ADMIN does not bypass group role)
            boolean canRemoveMember = createMode || current.isGroupAdmin(session.username());
            String roleText = createMode
                    ? "Người tạo nhóm (Admin nhóm)"
                    : current.roleDescriptionFor(session.username());
            JLabel roleLabel = new JLabel(roleText);
            roleLabel.setForeground(canRemoveMember ? Ui.SUCCESS : Ui.MUTED);
            Ui.field(p, 2, "Vai trò của bạn", roleLabel);

            Ui.field(p, 3, "Chọn người để thêm", new JComboBox<>(new String[]{
                "Vũ Thị Phương Thảo (@vuthithao)",
                "Ngô Thùy Dương (@ngothuyduong)",
                "Đặng Quang Huy (@dangquanghuy)"
            }));

            JButton addMemberBtn = Ui.button("Thêm", () -> Ui.demo(d));
            JButton removeMemberBtn = Ui.button("Xóa thành viên", () -> Ui.demo(d));
            removeMemberBtn.setEnabled(canRemoveMember);
            if (!canRemoveMember) {
                removeMemberBtn.setToolTipText(NON_ADMIN_REMOVE_TOOLTIP);
            }
            Ui.field(p, 4, "", Ui.row(addMemberBtn, removeMemberBtn));
            Ui.field(p, 5, "Quản trị nhóm", Ui.button("Gán admin", () -> Ui.demo(d)));

            JCheckBox encrypted = new JCheckBox("Bật mã hóa đầu cuối (thiết kế)");
            encrypted.setSelected(!createMode && current.encrypted());
            Ui.field(p, 6, "Bảo mật", encrypted);
            Ui.field(p, 7, "Trạng thái khóa", new JLabel("Chưa trao đổi khóa · Không có mã hóa thật ở phiên bản 1"));
            Ui.field(p, 8, "", Ui.primaryButton(createMode ? "Tạo nhóm" : "Lưu tên và tùy chọn", () -> Ui.demo(d)));
        }
        Ui.field(p, 10, "", Ui.button("Đóng", d::dispose));
        d.setContentPane(p); d.pack();
        d.setMinimumSize(new Dimension(680, 560));
        d.setSize(Math.max(680, d.getWidth()), Math.max(560, d.getHeight()));
        d.setLocationRelativeTo(owner);
        return d;
    }

    private void composeSpamReport(JDialog dialog, JPanel form) {
        String username = current.username();
        Ui.field(form, 0, "Người bị báo cáo", new JLabel(current.name() + " (@" + username + ")"));
        JComboBox<String> reasons = new JComboBox<>(new String[]{"Tin nhắn quảng cáo", "Lừa đảo", "Quấy rối", "Khác"});
        Ui.field(form, 1, "Lý do", reasons);
        JTextArea description = new JTextArea(4, 30);
        description.setLineWrap(true);
        description.setWrapStyleWord(true);
        Ui.field(form, 2, "Mô tả", new JScrollPane(description));
        JLabel feedback = new JLabel("Báo cáo đính kèm tin nhắn gần nhất bạn đã nhận từ người này.");
        JButton send = new JButton("Gửi báo cáo");
        send.addActionListener(event -> {
            String detail = description.getText().strip();
            String reason = (String) reasons.getSelectedItem();
            String content = detail.isEmpty() ? reason : reason + ": " + detail;
            send.setEnabled(false);
            feedback.setText("Đang gửi báo cáo…");
            runNetwork(() -> tcpClient.request("REPORT_SPAM", Map.of("peerUsername", username, "reason", content)),
                    response -> {
                        feedback.setText("Đã gửi báo cáo #" + response.path("reportId").asLong());
                        description.setEnabled(false);
                        reasons.setEnabled(false);
                    }, error -> {
                        feedback.setText(error);
                        send.setEnabled(true);
                    });
        });
        Ui.field(form, 3, "", feedback);
        Ui.field(form, 4, "", send);
    }

    private void composeWithLlm(JDialog dialog, JPanel form) {
        String selected = composer.getSelectedText();
        JTextArea source = new JTextArea(selected == null ? "" : selected, 4, 32);
        JTextArea suggestion = new JTextArea(5, 32);
        for (JTextArea input : List.of(source, suggestion)) {
            input.setLineWrap(true);
            input.setWrapStyleWord(true);
        }
        int start = composer.getSelectionStart();
        int end = composer.getSelectionEnd();
        JComboBox<String> mode = new JComboBox<>(new String[]{"Gợi ý soạn tin", "Chỉnh nội dung"});
        if (selected != null) mode.setSelectedIndex(1);
        JLabel feedback = new JLabel("Nội dung trong ô yêu cầu sẽ được gửi tới nhà cung cấp LLM.");
        JButton request = new JButton("Tạo gợi ý");
        JButton use = Ui.button("Đưa vào ô soạn tin", () -> {
            if (suggestion.getText().isBlank()) return;
            if (selected == null) composer.setText(suggestion.getText());
            else composer.replaceRange(suggestion.getText(), start, end);
            dialog.dispose();
        });
        use.setEnabled(false);
        request.addActionListener(event -> {
            String content = source.getText().strip();
            if (content.isBlank()) {
                feedback.setText("Nhập yêu cầu hoặc nội dung cần chỉnh.");
                return;
            }
            request.setEnabled(false);
            use.setEnabled(false);
            feedback.setText("Đang tạo gợi ý…");
            String selectedMode = mode.getSelectedIndex() == 0 ? "SUGGEST" : "REWRITE";
            runNetwork(() -> tcpClient.request("COMPOSE_SUGGESTION", Map.of("content", content,
                            "mode", selectedMode)), response -> {
                if (!dialog.isDisplayable()) return;
                suggestion.setText(response.path("suggestion").asText());
                feedback.setText("Bạn có thể sửa gợi ý trước khi sử dụng.");
                request.setEnabled(true);
                use.setEnabled(true);
            }, error -> {
                feedback.setText(error);
                request.setEnabled(true);
                use.setEnabled(!suggestion.getText().isBlank());
            });
        });
        Ui.field(form, 0, "Chế độ", mode);
        Ui.field(form, 1, "Nội dung đã chọn", new JScrollPane(source));
        Ui.field(form, 2, "", Ui.row(request, feedback));
        Ui.field(form, 3, "Gợi ý (có thể sửa)", new JScrollPane(suggestion));
        Ui.field(form, 4, "", use);
    }

    private String[] buildGroupMemberItems(boolean createMode, String initialMemberUsername) {
        if (!createMode && !current.members().isEmpty()) {
            return current.members().toArray(new String[0]);
        }
        List<String> items = new ArrayList<>();
        items.add(session.displayLabel() + " · Admin nhóm");
        String cleanTarget = initialMemberUsername == null
                ? ""
                : initialMemberUsername.strip().replace("@", "").toLowerCase(Locale.ROOT);
        if (!cleanTarget.isEmpty() && !cleanTarget.equalsIgnoreCase(session.username())) {
            items.add(ChatData.formatMemberEntry(cleanTarget, "Thành viên"));
        } else {
            items.add("Trần Thị Bích Ngọc (@tranthibich) · Thành viên");
            items.add("Lê Hoàng Nam (@lehoangnam) · Thành viên");
            items.add("Hoàng Quốc Việt (@hoangquocviet) · Thành viên");
        }
        return items.toArray(new String[0]);
    }

    void openDialog(String type) { createDialog(type).setVisible(true); }

    void openCreateGroupDialog(String initialMemberUsername) {
        createGroupDialog(initialMemberUsername).setVisible(true);
    }

    String buildHideConfirmationMessage() {
        int count = messages.selectedCount();
        return "Ẩn / xóa " + count + " tin nhắn đã chọn chỉ với bạn?";
    }

    private void confirmHideSelectedMessages() {
        int count = messages.selectedCount();
        if (count == 0) {
            JOptionPane.showMessageDialog(this, "Vui lòng chọn ít nhất một tin nhắn trước (nhấp vào tin nhắn để chọn một hoặc nhiều tin).");
            return;
        }
        if (JOptionPane.showConfirmDialog(
                this,
                buildHideConfirmationMessage(),
                "Xác nhận ẩn / xóa " + count + " tin nhắn",
                JOptionPane.OK_CANCEL_OPTION
        ) == JOptionPane.OK_OPTION) {
            if (live) hideHistory(false);
            else messages.hideSelectedMessages();
        }
    }

    private void confirmClearHistory() {
        if (JOptionPane.showConfirmDialog(
                this,
                "Xóa toàn bộ lịch sử trò chuyện này chỉ với bạn?",
                "Xác nhận xóa lịch sử",
                JOptionPane.OK_CANCEL_OPTION
        ) == JOptionPane.OK_OPTION) {
            if (live) hideHistory(true);
            else messages.hideAllInCurrentConversation();
        }
    }

    private void hideHistory(boolean all) {
        if (hiding || current.username().isEmpty()) return;
        if (group) {
            setSendStatus("Hãy chọn cuộc trò chuyện riêng để xóa lịch sử.", Ui.DANGER);
            return;
        }
        var conversation = current;
        List<Long> selected = all ? List.of() : messages.selectedMessageIds().stream()
                .filter(id -> id.startsWith("db-")).map(id -> Long.parseLong(id.substring(3))).toList();
        hiding = true;
        setSendStatus("Đang cập nhật lịch sử…", Ui.MUTED);
        runNetwork(() -> tcpClient.request("HIDE_DIRECT_MESSAGES", Map.of("peerUsername", conversation.username(),
                "messageIds", selected, "allHistory", all)), response -> {
            hiding = false;
            if (current.username().equals(conversation.username())) {
                messages.clearSelection();
                setSendStatus("Đã ẩn " + response.path("hidden").asInt() + " tin nhắn.", Ui.SUCCESS);
                loadPrivateConversationHistory(conversation);
            }
        }, error -> {
            hiding = false;
            setSendStatus(error, Ui.DANGER);
        });
    }

    <T> void runNetwork(Callable<T> task, Consumer<T> success, Consumer<String> failure) {
        new SwingWorker<T, Void>() {
            @Override protected T doInBackground() throws Exception { return task.call(); }
            @Override protected void done() {
                try {
                    success.accept(get());
                } catch (ExecutionException ex) {
                    failure.accept(ex.getCause().getMessage());
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    failure.accept("Thao tác bị gián đoạn.");
                }
            }
        }.execute();
    }
}
