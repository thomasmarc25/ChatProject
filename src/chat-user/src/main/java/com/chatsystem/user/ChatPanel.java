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
    private final boolean authenticatedDirectMode;
    private final AtomicLong loadSequence = new AtomicLong(0);
    private final AtomicLong conversationListLoadSequence = new AtomicLong(0);
    private final AtomicLong openConversationSequence = new AtomicLong(0);
    private volatile boolean directConversationsLoaded;
    private volatile boolean openingDirectConversation;
    private volatile String lastOpenConversationError;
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
    boolean showModalErrorOnOpenFailure = true;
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
        this.authenticatedDirectMode = this.tcpClient.isAuthenticated();
        this.live = this.authenticatedDirectMode;
        this.groupClient = this.tcpClient.groups();
        this.messages.setAuthenticatedDirectMode(this.authenticatedDirectMode);
        this.messages.setLiveOnly(this.live);
        List<ChatData.Conversation> previewConversations = ChatData.conversationsFor(this.session.username());
        List<ChatData.Conversation> groupPreviewConversations = this.live
                ? List.of()
                : previewConversations.stream().filter(ChatData.Conversation::group).toList();
        List<ChatData.Conversation> initialConversations = this.authenticatedDirectMode
                ? List.of()
                : previewConversations;
        this.current = initialConversations.isEmpty() ? null : initialConversations.get(0);
        this.messages.setAvailableConversations(initialConversations);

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

        conversationList = this.authenticatedDirectMode
                ? new ConversationListPanel(
                        initialConversations,
                        true,
                        groupPreviewConversations,
                        this::applyConversation,
                        this::refreshDirectConversations
                )
                : new ConversationListPanel(initialConversations, this::applyConversation);
        add(conversationList, BorderLayout.WEST);
        add(conversation);
        applyConversation(current);
        updateSelectionBar();
        if (this.authenticatedDirectMode) {
            refreshDirectConversations();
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

    boolean isDirectConversationsLoaded() {
        return directConversationsLoaded;
    }

    boolean isOpeningDirectConversation() {
        return openingDirectConversation;
    }

    String lastOpenConversationError() {
        return lastOpenConversationError;
    }

    /**
     * Reusable server-validated entry point to open a 1-to-1 private conversation with
     * {@code targetUsername}, even when that user is absent from the current conversation list.
     * Enforces server block, lock, and messaging rules, deduplicates the conversation list card
     * on reopen, and invokes {@code onOpened} only when the conversation is permitted.
     */
    void openDirectConversation(String targetUsername, Runnable onOpened, Consumer<String> onError) {
        String clean = targetUsername == null ? "" : targetUsername.strip().replace("@", "");
        if (clean.isEmpty()) {
            String msg = "Vui lòng chọn một người dùng để mở cuộc trò chuyện riêng.";
            lastOpenConversationError = msg;
            if (onError != null) {
                onError.accept(msg);
            } else if (showModalErrorOnOpenFailure) {
                JOptionPane.showMessageDialog(this, msg, "Mở cuộc trò chuyện riêng", JOptionPane.WARNING_MESSAGE);
            }
            return;
        }
        if (!authenticatedDirectMode) {
            lastOpenConversationError = null;
            conversationList.groupsOnly(false);
            selectConversationByTarget(clean);
            if (onOpened != null) {
                onOpened.run();
            }
            return;
        }

        final long reqId = openConversationSequence.incrementAndGet();
        openingDirectConversation = true;
        lastOpenConversationError = null;

        new SwingWorker<DirectMessageTcpClient.DirectConversationPayload, Void>() {
            @Override
            protected DirectMessageTcpClient.DirectConversationPayload doInBackground() throws Exception {
                return tcpClient.openDirectConversation(clean);
            }

            @Override
            protected void done() {
                if (reqId != openConversationSequence.get()) {
                    return;
                }
                openingDirectConversation = false;
                try {
                    DirectMessageTcpClient.DirectConversationPayload payload = get();
                    ChatData.Conversation opened = payload.toChatConversation();
                    conversationList.upsertAndSelectDirectConversation(opened);
                    messages.setAvailableConversations(conversationList.conversations());
                    if (onOpened != null) {
                        onOpened.run();
                    }
                    composer.requestFocusInWindow();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    String msg = "Yêu cầu mở cuộc trò chuyện bị gián đoạn.";
                    lastOpenConversationError = msg;
                    if (onError != null) {
                        onError.accept(msg);
                    } else if (showModalErrorOnOpenFailure) {
                        JOptionPane.showMessageDialog(ChatPanel.this, msg, "Không thể mở cuộc trò chuyện", JOptionPane.ERROR_MESSAGE);
                    }
                } catch (ExecutionException ex) {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    String msg = (cause.getMessage() == null || cause.getMessage().isBlank())
                            ? "Không thể mở cuộc trò chuyện riêng với người dùng này."
                            : cause.getMessage();
                    lastOpenConversationError = msg;
                    if (onError != null) {
                        onError.accept(msg);
                    } else if (showModalErrorOnOpenFailure) {
                        JOptionPane.showMessageDialog(ChatPanel.this, msg, "Không thể mở cuộc trò chuyện", JOptionPane.WARNING_MESSAGE);
                    }
                }
            }
        }.execute();
    }

    /**
     * Loads the authenticated user's persisted 1-to-1 direct conversations from PostgreSQL
     * via the TCP server ({@code GET_DIRECT_CONVERSATIONS}), replacing any mock direct list.
     */
    void refreshDirectConversations() {
        if (!authenticatedDirectMode) {
            return;
        }
        final long reqId = conversationListLoadSequence.incrementAndGet();
        directConversationsLoaded = false;
        conversationList.setLoadingState();

        new SwingWorker<List<DirectMessageTcpClient.DirectConversationPayload>, Void>() {
            @Override
            protected List<DirectMessageTcpClient.DirectConversationPayload> doInBackground() throws Exception {
                return tcpClient.fetchDirectConversations();
            }

            @Override
            protected void done() {
                if (reqId != conversationListLoadSequence.get()) {
                    return;
                }
                try {
                    List<DirectMessageTcpClient.DirectConversationPayload> payloads = get();
                    List<ChatData.Conversation> mapped = new ArrayList<>(payloads.size());
                    for (DirectMessageTcpClient.DirectConversationPayload payload : payloads) {
                        mapped.add(payload.toChatConversation());
                    }
                    messages.setAvailableConversations(mapped);
                    conversationList.setDirectConversations(mapped);
                    directConversationsLoaded = true;
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    conversationList.setLoadError("Yêu cầu tải danh sách cuộc trò chuyện bị gián đoạn.");
                    directConversationsLoaded = true;
                } catch (ExecutionException ex) {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    String msg = cause.getMessage();
                    conversationList.setLoadError((msg == null || msg.isBlank())
                            ? "Không thể tải danh sách cuộc trò chuyện từ máy chủ."
                            : msg);
                    directConversationsLoaded = true;
                }
            }
        }.execute();
    }

    /**
     * Handles the "Gửi" button:
     * - For private conversations: sends the message over a regular TCP socket (JSON) to the
     *   Spring Boot server, clears the composer ONLY after PostgreSQL persistence succeeds,
     *   and preserves the draft text on failure so the user can retry.
     * - For group conversations: checks the current mode and encrypts on this device when enabled.
     */
    void handleSendButton() {
        if (sending) {
            return;
        }
        if (current == null || current.username().isEmpty()) {
            setSendStatus("Chưa có cuộc trò chuyện nào được chọn.", Ui.MUTED);
            return;
        }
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
                    if (current != null && current.username().equals(receiverUsername) && composer.getText().strip().equals(text)) {
                        composer.setText("");
                    }
                    boolean hadLive = messages.hasLiveMessages(receiverUsername);
                    messages.appendLiveMessage(receiverUsername, savedMsg);
                    String previewText = authenticatedDirectMode ? "Bạn: " + savedMsg.text() : savedMsg.text();
                    conversationList.updatePreview(receiverUsername, previewText, savedMsg.time());
                    setSendStatus("Đã gửi và lưu tin nhắn thành công lúc " + savedMsg.time() + " (ID #" + saved.id() + ").", Ui.SUCCESS);

                    if (!hadLive || (current != null && current.username().equals(receiverUsername))) {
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
        if (groupClient == null) {
            finishSend();
            setSendStatus("Chưa khởi tạo phiên nhóm/mã hóa. Vui lòng đăng xuất và đăng nhập lại.", Ui.DANGER);
            return;
        }
        long id = GroupChatClient.groupId(conversation);
        runNetwork(() -> {
            groupClient.send(id, pending.content(), pending.requestId());
            return null;
        }, ignored -> {
            finishSend();
            pendingSends.remove(conversation.username());
            if (current != null && current.username().equals(conversation.username())) {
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
        loadPrivateConversationHistory(conversation, null);
    }

    void loadPrivateConversationHistory(ChatData.Conversation conversation, String highlightMessageId) {
        if (!live || conversation == null || conversation.group() || conversation.username().isEmpty()) {
            return;
        }
        final long requestId = loadSequence.incrementAndGet();
        final long fetchStartSeq = messages.currentLivePushSequence();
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
                    messages.mergeLiveMessages(peerUsername, mapped, fetchStartSeq);
                    List<ChatData.Message> mergedCurrent = messages.currentMessages();
                    if (!mergedCurrent.isEmpty()) {
                        ChatData.Message latest = mergedCurrent.get(mergedCurrent.size() - 1);
                        String previewText = (authenticatedDirectMode && latest.outgoing())
                                ? "Bạn: " + latest.text()
                                : latest.text();
                        conversationList.updatePreview(peerUsername, previewText, latest.time());
                    }
                    if (highlightMessageId != null && !highlightMessageId.isBlank()) {
                        messages.highlightAndScrollTo(highlightMessageId);
                    }
                } catch (ExecutionException ex) {
                    setSendStatus(ex.getCause().getMessage(), Ui.DANGER);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }
        }.execute();
    }

    /**
     * Handles a server-pushed {@code DIRECT_MESSAGE_RECEIVED} payload safely on the Swing EDT.
     * Updates the live transcript (deduplicated by message ID) and the conversation list card
     * without requiring a manual refresh, while remaining safe against concurrent history reloads.
     */
    void onLiveDirectMessageReceived(DirectMessageTcpClient.DirectMessagePayload payload) {
        if (payload == null) {
            return;
        }
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> onLiveDirectMessageReceived(payload));
            return;
        }
        String viewerUsername = session.username();
        String sender = payload.senderUsername() == null ? "" : payload.senderUsername().strip();
        String receiver = payload.receiverUsername() == null ? "" : payload.receiverUsername().strip();
        if (sender.isEmpty() || receiver.isEmpty()) {
            return;
        }
        boolean outgoing = sender.equalsIgnoreCase(viewerUsername);
        if (!outgoing && !receiver.equalsIgnoreCase(viewerUsername)) {
            return;
        }
        String peerUsername = outgoing ? receiver : sender;
        String peerDisplayName;
        if (!outgoing && payload.senderFullName() != null && !payload.senderFullName().isBlank()) {
            peerDisplayName = payload.senderFullName().strip();
        } else {
            String existingName = conversationList.findDirectConversationName(peerUsername);
            peerDisplayName = (existingName != null && !existingName.isBlank()) ? existingName : peerUsername;
        }

        ChatData.Message chatMessage = payload.toChatMessage(viewerUsername);
        String previewText = outgoing ? "Bạn: " + chatMessage.text() : chatMessage.text();
        ChatData.Conversation peerCard = new ChatData.Conversation(
                peerUsername,
                peerDisplayName,
                DirectMessageTcpClient.DirectConversationPayload.deriveInitial(peerDisplayName, peerUsername),
                DirectMessageTcpClient.DirectConversationPayload.deriveAvatarColor(peerUsername),
                previewText,
                chatMessage.time(),
                !outgoing,
                false,
                false,
                List.of()
        );

        boolean hadOpenConversation = current != null;
        boolean sameAsCurrent = hadOpenConversation && !group && current.username().equalsIgnoreCase(peerUsername);

        messages.appendLiveMessage(peerUsername, chatMessage);
        conversationList.upsertIncomingDirectConversation(peerCard, !hadOpenConversation);
        messages.setAvailableConversations(conversationList.conversations());

        if (sameAsCurrent && !outgoing) {
            status.setText("● Đang hoạt động");
            status.setForeground(Ui.SUCCESS);
        }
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
        if (conversationList.selectByUsernameOrName(clean)) {
            return;
        }
        openDirectConversation(clean, null, err -> setSendStatus(err, Ui.DANGER));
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
            if (changed && !group && current != null) loadPrivateConversationHistory(current);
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
                    if (!group && current != null) {
                        String currentUsername = current.username();
                        peers.stream().filter(peer -> peer.username().equalsIgnoreCase(currentUsername))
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
        if (!live || groupClient == null) return;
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
            if (group && current != null) {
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
        if (groupHistoryLoading || groupClient == null || conversation == null) return;
        groupHistoryLoading = true;
        runNetwork(() -> groupClient.history(GroupChatClient.groupId(conversation)), snapshot -> {
            groupHistoryLoading = false;
            if (current == null || !current.username().equals(conversation.username())) return;
            current = snapshot.conversation();
            updateConversationHeader();
            messages.setLiveMessages(current.username(), snapshot.messages());
        }, error -> {
            groupHistoryLoading = false;
            if (current != null && current.username().equals(conversation.username())) setSendStatus(error, Ui.DANGER);
        });
    }

    private void applyConversation(ChatData.Conversation conversation) {
        if (conversation == null) {
            current = null;
            group = false;
            title.setText("Chưa có cuộc trò chuyện");
            avatar.setIcon(new AvatarIcon("?", Ui.MUTED, 46));
            status.setText("● Chưa chọn cuộc trò chuyện");
            status.setForeground(Ui.MUTED);
            search.setText("");
            searchSummary.setVisible(false);
            setSendStatus("", Ui.MUTED);
            composer.setEnabled(false);
            sendButton.setEnabled(false);
            messages.showEmptyConversationState(
                    "Bạn chưa có cuộc trò chuyện riêng nào. Hãy chọn một người bạn ở mục Bạn bè để bắt đầu nhắn tin."
            );
            return;
        }
        composer.setEnabled(true);
        sendButton.setEnabled(true);
        boolean sameThread = current != null
                && conversation.username().equalsIgnoreCase(current.username())
                && conversation.name().equals(title.getText());
        if (sameThread) {
            current = conversation;
            status.setText(conversation.encrypted()
                    ? (live ? "E2EE · " + conversation.members().size() + " thành viên"
                            : "● E2EE · " + conversation.members().size() + " thành viên · Dữ liệu mẫu")
                    : conversation.group() ? "● " + conversation.members().size() + " thành viên"
                    : conversation.online() ? "● Đang hoạt động" : "● Ngoại tuyến");
            status.setForeground(conversation.online() ? Ui.SUCCESS : Ui.MUTED);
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
        String peer = current == null ? "" : current.username();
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
            if (current == null || !current.username().equalsIgnoreCase(peer)) {
                conversationList.open(new ChatData.Conversation(peer, hit.get().name(),
                        peer.substring(0, 1).toUpperCase(Locale.ROOT), Ui.BLUE, "", "", false,
                        false, false, List.of()));
            }
            if (current != null) {
                loadPrivateConversationHistory(current, target.messageId());
            }
            return;
        }
        search.setText("");
        searchBar.setVisible(false);
        searchSummary.setVisible(false);

        if (current == null || !current.username().equalsIgnoreCase(target.conversationUsername())) {
            conversationList.groupsOnly(false);
            selectConversationByTarget(target.conversationUsername());
        }
        messages.filter("", false);
        messages.highlightAndScrollTo(target.messageId());
        revalidate();
        repaint();
    }

    private void showDetails(JButton anchor) {
        if (current == null) {
            JOptionPane.showMessageDialog(
                    this,
                    "Chưa có cuộc trò chuyện nào được chọn.",
                    "Chi tiết cuộc trò chuyện",
                    JOptionPane.INFORMATION_MESSAGE
            );
            return;
        }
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
        if (live && type.equals("create")) {
            if (groupClient != null) return new GroupDialogs(this, groupClient).create(initialMemberUsername);
            return unavailableGroupDialog("Tạo nhóm chat");
        }
        if (live && type.equals("group") && group) {
            if (groupClient != null && current != null) return new GroupDialogs(this, groupClient).manage(GroupChatClient.groupId(current));
            return unavailableGroupDialog("Quản lý nhóm chat");
        }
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
        } else if (type.equals("spam")) {
            String targetUsername = (current != null && !current.group()) ? current.username() : "";
            String targetName = (current != null && !current.group())
                    ? current.name()
                    : (current != null && current.group()
                            ? "(Nhóm chat — chỉ hỗ trợ báo cáo tài khoản cá nhân 1-1)"
                            : "(Chưa chọn)");
            boolean isSampleSpamThread = !tcpClient.isAuthenticated()
                    && ChatData.SAMPLE_SPAM_REPORTED_USERNAME.equals(targetUsername);

            ChatData.Message evidenceMsg = (tcpClient.isAuthenticated() && current != null && !current.group())
                    ? messages.latestEvidenceMessage()
                    : null;
            Long evidenceDirectMessageId = parsePersistedMessageId(evidenceMsg);

            Ui.field(p, 0, "Người báo cáo", new JLabel(session.displayLabel()));
            Ui.field(p, 1, "Người bị báo cáo", new JLabel(
                    targetUsername.isEmpty() ? targetName : targetName + " (@" + targetUsername + ")"
            ));
            JComboBox<String> reasonBox = new JComboBox<>(new String[]{"Tin nhắn quảng cáo", "Lừa đảo", "Quấy rối", "Khác"});
            if (isSampleSpamThread) reasonBox.setSelectedItem("Lừa đảo");
            Ui.field(p, 2, "Lý do", reasonBox);
            JTextArea desc = new JTextArea(4, 30);
            desc.setLineWrap(true); desc.setWrapStyleWord(true);
            if (isSampleSpamThread) {
                desc.setText(ChatData.SAMPLE_SPAM_REASON + "\nBản chụp tin nhắn mẫu: \"" + ChatData.SAMPLE_SPAM_SNAPSHOT + "\"");
            } else if (evidenceMsg != null && evidenceMsg.text() != null && !evidenceMsg.text().isBlank()) {
                desc.setText(evidenceMsg.text());
            }
            Ui.field(p, 3, "Mô tả & Bản chụp", new JScrollPane(desc));

            JLabel statusLabel = new JLabel(
                    evidenceDirectMessageId != null
                            ? "Đính kèm tin nhắn #" + evidenceDirectMessageId + " từ cuộc trò chuyện hiện tại."
                            : (tcpClient.isAuthenticated()
                                    ? "Báo cáo sẽ được lưu vào PostgreSQL qua máy chủ TCP (" + tcpClient.endpoint() + ")."
                                    : "Chế độ xem trước — đăng nhập tài khoản thật để gửi báo cáo spam.")
            );
            statusLabel.setForeground(Ui.MUTED);
            Ui.field(p, 4, "Trạng thái", statusLabel);

            JButton submitBtn = Ui.primaryButton("Gửi báo cáo", () -> {});
            submitBtn.addActionListener(ev -> {
                if (!tcpClient.isAuthenticated()) {
                    statusLabel.setForeground(Ui.DANGER);
                    statusLabel.setText("Phiên xem trước chưa xác thực — vui lòng đăng nhập tài khoản thật để gửi báo cáo.");
                    return;
                }
                if (current == null || current.group() || targetUsername.isBlank()) {
                    statusLabel.setForeground(Ui.DANGER);
                    statusLabel.setText("Vui lòng mở cuộc trò chuyện riêng 1-1 với tài khoản cần báo cáo.");
                    return;
                }
                String reason = reasonBox.getSelectedItem() != null ? reasonBox.getSelectedItem().toString().trim() : "";
                if (reason.isEmpty()) {
                    statusLabel.setForeground(Ui.DANGER);
                    statusLabel.setText("Vui lòng chọn lý do báo cáo spam.");
                    return;
                }
                String snapshot = desc.getText() != null ? desc.getText().trim() : "";

                submitBtn.setEnabled(false);
                submitBtn.setText("Đang gửi...");
                d.getRootPane().putClientProperty("spam.inProgress", Boolean.TRUE);
                statusLabel.setForeground(Ui.MUTED);
                statusLabel.setText("Đang gửi báo cáo spam lên máy chủ...");

                new SwingWorker<DirectMessageTcpClient.SpamReportPayload, Void>() {
                    @Override
                    protected DirectMessageTcpClient.SpamReportPayload doInBackground() throws Exception {
                        return tcpClient.submitSpamReport(
                                targetUsername,
                                evidenceDirectMessageId,
                                reason,
                                snapshot.isEmpty() ? null : snapshot
                        );
                    }

                    @Override
                    protected void done() {
                        d.getRootPane().putClientProperty("spam.inProgress", Boolean.FALSE);
                        try {
                            DirectMessageTcpClient.SpamReportPayload saved = get();
                            d.getRootPane().putClientProperty("spam.submittedReportId", saved.id());
                            statusLabel.setForeground(Ui.SUCCESS);
                            statusLabel.setText("Đã lưu báo cáo spam #" + saved.id()
                                    + " đối với @" + saved.reportedUsername() + " (Trạng thái: Chờ xử lý).");
                            submitBtn.setText("Đã gửi báo cáo");
                            submitBtn.setEnabled(false);
                        } catch (Exception ex) {
                            Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                            String msg = (cause.getMessage() == null || cause.getMessage().isBlank())
                                    ? "Không thể gửi báo cáo spam lên máy chủ TCP."
                                    : cause.getMessage();
                            statusLabel.setForeground(Ui.DANGER);
                            statusLabel.setText(msg);
                            submitBtn.setText("Gửi báo cáo");
                            submitBtn.setEnabled(true);
                        }
                    }
                }.execute();
            });
            Ui.field(p, 5, "", submitBtn);

            d.getRootPane().putClientProperty("spam.reasonBox", reasonBox);
            d.getRootPane().putClientProperty("spam.descArea", desc);
            d.getRootPane().putClientProperty("spam.submitButton", submitBtn);
            d.getRootPane().putClientProperty("spam.statusLabel", statusLabel);
            d.getRootPane().putClientProperty("spam.inProgress", Boolean.FALSE);
        } else {
            boolean createMode = type.equals("create") || current == null;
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

    private static Long parsePersistedMessageId(ChatData.Message msg) {
        if (msg == null || msg.id() == null || !msg.id().startsWith("db-")) {
            return null;
        }
        try {
            long parsed = Long.parseLong(msg.id().substring(3));
            return parsed > 0 ? parsed : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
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
        if (!createMode && current != null && !current.members().isEmpty()) {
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
        if (hiding || current == null || current.username().isEmpty()) return;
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
            if (current != null && current.username().equals(conversation.username())) {
                messages.clearSelection();
                setSendStatus("Đã ẩn " + response.path("hidden").asInt() + " tin nhắn.", Ui.SUCCESS);
                loadPrivateConversationHistory(conversation);
            }
        }, error -> {
            hiding = false;
            setSendStatus(error, Ui.DANGER);
        });
    }

    private JDialog unavailableGroupDialog(String dialogTitle) {
        Window owner = SwingUtilities.getWindowAncestor(this);
        JDialog d = new JDialog(owner, dialogTitle, Dialog.ModalityType.APPLICATION_MODAL);
        JPanel p = Ui.form();
        JLabel msg = new JLabel("Chưa khởi tạo phiên nhóm/mã hóa E2EE. Vui lòng đăng xuất và đăng nhập lại.");
        msg.setForeground(Ui.DANGER);
        Ui.field(p, 0, "Trạng thái", msg);
        Ui.field(p, 1, "", Ui.button("Đóng", d::dispose));
        d.setContentPane(p);
        d.pack();
        d.setLocationRelativeTo(owner);
        return d;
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
