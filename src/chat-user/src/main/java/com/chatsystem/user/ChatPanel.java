package com.chatsystem.user;

import javax.swing.*;
import java.awt.*;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Main Swing chat screen matching the team's three-column reference.
 * Supports real TCP + JSON private offline messaging (Requirement 11b) backed by
 * the Spring Boot server and PostgreSQL, while preserving Version 1 mock fallbacks
 * for group conversations and offline UI previews.
 */
final class ChatPanel extends JPanel {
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
        this.messages.setAuthenticatedDirectMode(this.authenticatedDirectMode);
        List<ChatData.Conversation> previewConversations = ChatData.conversationsFor(this.session.username());
        List<ChatData.Conversation> groupPreviewConversations = previewConversations.stream()
                .filter(ChatData.Conversation::group)
                .toList();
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
     * - For group conversations: keeps the existing Version 1 preview dialog.
     */
    void handleSendButton() {
        if (current == null) {
            setSendStatus("Chưa có cuộc trò chuyện nào được chọn.", Ui.MUTED);
            return;
        }
        if (group) {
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

        sendButton.setEnabled(false);
        setSendStatus("Đang gửi tin nhắn tới máy chủ (" + tcpClient.endpoint() + ")...", Ui.MUTED);

        new SwingWorker<DirectMessageTcpClient.DirectMessagePayload, Void>() {
            @Override
            protected DirectMessageTcpClient.DirectMessagePayload doInBackground() throws Exception {
                return tcpClient.sendDirectMessage(senderUsername, receiverUsername, text);
            }

            @Override
            protected void done() {
                sendButton.setEnabled(true);
                try {
                    DirectMessageTcpClient.DirectMessagePayload saved = get();
                    ChatData.Message savedMsg = saved.toChatMessage(senderUsername);

                    // Clear composer ONLY after server save succeeds
                    composer.setText("");
                    boolean hadLive = messages.hasLiveMessages(receiverUsername);
                    messages.appendLiveMessage(receiverUsername, savedMsg);
                    String previewText = authenticatedDirectMode ? "Bạn: " + savedMsg.text() : savedMsg.text();
                    conversationList.updatePreview(receiverUsername, previewText, savedMsg.time());
                    setSendStatus("Đã gửi và lưu tin nhắn thành công lúc " + savedMsg.time() + " (ID #" + saved.id() + ").", Ui.SUCCESS);

                    if (!hadLive) {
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

    /**
     * Loads the persisted 1-to-1 conversation history from PostgreSQL via TCP + JSON.
     * Deduplicates by message ID in {@link MessageListPanel#setLiveMessages} so reopening
     * the conversation never creates duplicate rows. Falls back silently to Version 1 mock
     * messages when the TCP server is offline (preserving PreviewCapture compatibility).
     */
    void loadPrivateConversationHistory(ChatData.Conversation conversation) {
        if (conversation == null || conversation.group()) {
            return;
        }
        final long requestId = loadSequence.incrementAndGet();
        final long fetchStartSeq = messages.currentLivePushSequence();
        final String viewerUsername = session.username();
        final String peerUsername = conversation.username();

        new SwingWorker<List<DirectMessageTcpClient.DirectMessagePayload>, Void>() {
            @Override
            protected List<DirectMessageTcpClient.DirectMessagePayload> doInBackground() throws Exception {
                return tcpClient.fetchDirectMessages(viewerUsername, peerUsername);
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
                } catch (Exception ignored) {
                    // Server is not running (e.g. offline UI preview / PreviewCapture): keep Version 1 mock fixtures.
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
            selectionLabel.setText("Mẹo: Nhấp vào một hoặc nhiều tin nhắn bên dưới để chọn và ẩn/xóa trên bộ nhớ.");
            selectionActions.setVisible(false);
        } else {
            selectionBar.setBackground(Ui.SOFT_BLUE);
            selectionLabel.setForeground(Ui.BLUE);
            selectionLabel.setFont(selectionLabel.getFont().deriveFont(Font.BOLD, 12f));
            selectionLabel.setText("Đã chọn " + count + " tin nhắn trong cuộc trò chuyện hiện tại");
            hideSelectedBtn.setText("Ẩn/Xóa (" + count + ")");
            hideSelectedBtn.setPreferredSize(new Dimension(hideSelectedBtn.getPreferredSize().width + 8, 30));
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
        if (!conversationList.selectByUsernameOrName(clean) && authenticatedDirectMode) {
            ChatData.Conversation opened = conversationList.ensureDirectConversation(
                    clean,
                    ChatData.fullNameForUsername(clean)
            );
            if (opened != null) {
                messages.setAvailableConversations(conversationList.conversations());
            }
        }
    }

    void showGroups() { conversationList.groupsOnly(true); }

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
            status.setText(conversation.encrypted() ? "● E2EE · " + conversation.members().size() + " thành viên · Dữ liệu mẫu"
                    : conversation.group() ? "● " + conversation.members().size() + " thành viên"
                    : conversation.online() ? "● Đang hoạt động" : "● Ngoại tuyến");
            status.setForeground(conversation.online() ? Ui.SUCCESS : Ui.MUTED);
            if (!conversation.group()) {
                loadPrivateConversationHistory(conversation);
            }
            return;
        }
        current = conversation; group = conversation.group();
        title.setText(conversation.name());
        avatar.setIcon(new AvatarIcon(conversation.initials(), conversation.color(), 46));
        status.setText(conversation.encrypted() ? "● E2EE · " + conversation.members().size() + " thành viên · Dữ liệu mẫu"
                : group ? "● " + conversation.members().size() + " thành viên"
                : conversation.online() ? "● Đang hoạt động" : "● Ngoại tuyến");
        status.setForeground(conversation.online() ? Ui.SUCCESS : Ui.MUTED);
        search.setText(""); searchSummary.setVisible(false);
        setSendStatus("", Ui.MUTED);
        messages.filter("", false); messages.conversation(conversation);
        if (!group) {
            loadPrivateConversationHistory(conversation);
        }
    }

    void showSearch(boolean visible) {
        searchBar.setVisible(visible);
        if (visible) search.requestFocusInWindow();
        else { search.setText(""); messages.filter("", false); searchSummary.setVisible(false); }
        revalidate(); repaint();
    }

    void searchMessages() {
        messages.filter(search.getText(), scope.getSelectedIndex() == 1);
        searchSummary.setText(messages.visibleCount() + " kết quả trong " +
                (scope.getSelectedIndex() == 1 ? "toàn bộ lịch sử" : "cuộc trò chuyện này")
                + (messages.visibleCount() > 0 ? " — Nhấn \"Đi tới tin nhắn\" để mở ngữ cảnh gốc" : ""));
        searchSummary.setVisible(true);
        revalidate();
    }

    /**
     * Jumps to an exact search result occurrence: opens its source conversation,
     * restores the full transcript, scrolls to the exact message, and highlights it in context.
     */
    void jumpToMessage(ChatData.MessageTarget target) {
        if (target == null) return;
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
        item(menu, hideLabel, this::confirmHideSelectedMessages);
        item(menu, "Xóa lịch sử trò chuyện", this::confirmClearHistory);
        item(menu, "Báo cáo spam", () -> openDialog("spam"));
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
        Window owner = SwingUtilities.getWindowAncestor(this);
        JDialog d = new JDialog(owner, switch (type) {
            case "llm" -> "Trợ lý soạn tin";
            case "spam" -> "Báo cáo spam";
            case "create" -> "Tạo nhóm chat";
            default -> "Quản lý nhóm chat";
        }, Dialog.ModalityType.APPLICATION_MODAL);
        JPanel p = Ui.form();
        if (type.equals("llm")) {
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
        return "Ẩn / xóa " + count + " tin nhắn đã chọn chỉ với bạn?\nThao tác xem trước trên bộ nhớ (Phiên bản 1, chưa lưu lên máy chủ).";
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
            messages.hideSelectedMessages();
        }
    }

    private void confirmClearHistory() {
        if (JOptionPane.showConfirmDialog(
                this,
                "Xóa toàn bộ lịch sử trò chuyện này chỉ với bạn?\nThao tác xem trước trên bộ nhớ (Phiên bản 1, chưa lưu lên máy chủ).",
                "Xác nhận xóa lịch sử",
                JOptionPane.OK_CANCEL_OPTION
        ) == JOptionPane.OK_OPTION) {
            messages.hideAllInCurrentConversation();
        }
    }
}
