package com.chatsystem.admin.ui;

import com.chatsystem.admin.components.StatCard;
import com.chatsystem.admin.data.MockUserRepository;
import com.chatsystem.admin.model.User;
import com.chatsystem.admin.model.UserFriendRecord;
import com.chatsystem.admin.table.UserTableModel;
import com.chatsystem.admin.theme.AppTheme;
import com.chatsystem.user.DirectMessageTcpClient;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.JTableHeader;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumnModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Window;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionAdapter;
import java.text.Collator;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Main User Management screen panel.
 * Displays page intro, 4 summary stat cards, search/filter/sort toolbar with
 * distinct Account Status and Online Presence controls, styled Vietnamese mock user JTable
 * with dual status badges and row actions, and a pagination bar.
 */
public class UserManagementPanel extends JPanel {

    private static final String[] ACCOUNT_STATUS_OPTIONS = {
            "Tất cả TK",
            "Hoạt động",
            "Đã khóa"
    };

    private static final String[] PRESENCE_FILTER_OPTIONS = {
            "Tất cả phiên",
            "Trực tuyến",
            "Ngoại tuyến"
    };

    private static final String[] SORT_OPTIONS = {
            "Cũ nhất",
            "Mới nhất",
            "Tên A–Z",
            "Tên Z–A"
    };

    public static final int DEFAULT_PAGE_SIZE = 10;

    private final MockUserRepository userRepository;
    private final DirectMessageTcpClient tcpClient;
    private final boolean liveServerMode;
    private final UserTableModel tableModel;
    private final JTable userTable;
    private final AtomicLong loadSequence = new AtomicLong(0);
    private final Timer searchDebounceTimer;

    private StatCard totalCard;
    private StatCard onlineCard;
    private StatCard offlineCard;
    private StatCard lockedCard;

    private JTextField searchField;
    private JComboBox<String> accountStatusCombo;
    private JComboBox<String> presenceCombo;
    private JComboBox<String> sortCombo;
    private JButton refreshButton;
    private JLabel recordCountLabel;
    private JPanel paginationButtonsPanel;
    private JPanel actionFeedbackBanner;
    private JLabel actionFeedbackLabel;

    private int currentPage = 1;
    private int totalPages = 1;
    private int lastTotalMatched = 0;
    private int lastSystemTotal = 0;
    private String lastActionFeedback = "";
    private volatile boolean liveLoadFinished = false;
    private boolean suppressFilterEvents = false;

    public UserManagementPanel(MockUserRepository userRepository) {
        this(userRepository, null);
    }

    public UserManagementPanel(MockUserRepository userRepository, DirectMessageTcpClient tcpClient) {
        super(new BorderLayout(0, AppTheme.SPACING_MD));
        this.userRepository = userRepository;
        this.tcpClient = tcpClient;
        this.liveServerMode = tcpClient != null && tcpClient.isAuthenticated();
        this.tableModel = new UserTableModel(this.liveServerMode ? List.of() : userRepository.getUsers());
        this.userTable = new JTable(tableModel);
        this.searchDebounceTimer = new Timer(180, e -> {
            currentPage = 1;
            loadOrFilterUsers();
        });
        this.searchDebounceTimer.setRepeats(false);

        setBackground(AppTheme.PAGE_BG);
        setBorder(BorderFactory.createEmptyBorder(
                AppTheme.CONTENT_PADDING - 4,
                AppTheme.CONTENT_PADDING,
                AppTheme.CONTENT_PADDING - 4,
                AppTheme.CONTENT_PADDING
        ));

        JPanel topSection = new JPanel(new BorderLayout(0, AppTheme.SPACING_MD));
        topSection.setOpaque(false);
        topSection.add(createPageIntroBar(), BorderLayout.NORTH);
        topSection.add(createSummaryCardsRow(), BorderLayout.CENTER);

        add(topSection, BorderLayout.NORTH);
        add(createMainTableCard(), BorderLayout.CENTER);

        if (!this.liveServerMode) {
            this.userRepository.addDataChangeListener(this::applyMockFiltersAndSort);
        }
        loadOrFilterUsers();
    }

    private JPanel createPageIntroBar() {
        JPanel introPanel = new JPanel(new BorderLayout(AppTheme.SPACING_MD, 0));
        introPanel.setOpaque(false);

        JPanel textGroup = new JPanel();
        textGroup.setLayout(new BoxLayout(textGroup, BoxLayout.Y_AXIS));
        textGroup.setOpaque(false);

        JLabel titleLabel = new JLabel("Quản lý người dùng");
        titleLabel.setFont(AppTheme.FONT_PAGE_TITLE);
        titleLabel.setForeground(AppTheme.TEXT_PRIMARY);
        titleLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel subtitleLabel = new JLabel(liveServerMode
                ? "Quản lý tài khoản và thông tin người dùng · Dữ liệu PostgreSQL (TCP " + tcpClient.endpoint() + ")"
                : "Quản lý tài khoản và thông tin người dùng trong hệ thống");
        subtitleLabel.setFont(AppTheme.FONT_BODY);
        subtitleLabel.setForeground(AppTheme.TEXT_SECONDARY);
        subtitleLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        textGroup.add(titleLabel);
        textGroup.add(Box.createVerticalStrut(4));
        textGroup.add(subtitleLabel);

        JPanel buttonWrapper = new JPanel(new GridBagLayout());
        buttonWrapper.setOpaque(false);

        JButton addUserButton = createPrimaryActionButton("+ Thêm người dùng");
        addUserButton.setPreferredSize(new Dimension(176, AppTheme.CONTROL_HEIGHT));
        addUserButton.addActionListener(e -> openUserFormDialog(null));
        buttonWrapper.add(addUserButton);

        introPanel.add(textGroup, BorderLayout.WEST);
        introPanel.add(buttonWrapper, BorderLayout.EAST);
        return introPanel;
    }

    private JPanel createSummaryCardsRow() {
        JPanel cardsGrid = new JPanel(new GridLayout(1, 4, AppTheme.SPACING_MD, 0));
        cardsGrid.setOpaque(false);

        totalCard = new StatCard(
                "Tổng người dùng",
                userRepository.getTotalCount(),
                "Tổng số tài khoản",
                AppTheme.PRIMARY,
                AppTheme.PRIMARY_SOFT_BG
        );

        onlineCard = new StatCard(
                "Đang hoạt động",
                userRepository.getActiveOnlineCount(),
                "Đang trực tuyến",
                AppTheme.SUCCESS,
                AppTheme.SUCCESS_BG
        );

        offlineCard = new StatCard(
                "Ngoại tuyến",
                userRepository.getOfflineCount(),
                "Tạm ngắt kết nối",
                AppTheme.TEXT_SECONDARY,
                AppTheme.NEUTRAL_BG
        );

        lockedCard = new StatCard(
                "Tài khoản bị khóa",
                userRepository.getLockedCount(),
                "Đang bị hạn chế",
                AppTheme.DANGER,
                AppTheme.DANGER_BG
        );

        cardsGrid.add(totalCard);
        cardsGrid.add(onlineCard);
        cardsGrid.add(offlineCard);
        cardsGrid.add(lockedCard);

        return cardsGrid;
    }

    private JPanel createMainTableCard() {
        JPanel tableCard = new JPanel(new BorderLayout());
        tableCard.setBackground(AppTheme.SURFACE_CARD);
        tableCard.setBorder(BorderFactory.createLineBorder(AppTheme.BORDER, 1, true));

        JPanel northContainer = new JPanel();
        northContainer.setLayout(new BoxLayout(northContainer, BoxLayout.Y_AXIS));
        northContainer.setBackground(AppTheme.SURFACE_CARD);
        northContainer.add(createFilterToolbar());
        northContainer.add(createActionFeedbackBanner());

        tableCard.add(northContainer, BorderLayout.NORTH);
        tableCard.add(createTableScrollPane(), BorderLayout.CENTER);
        tableCard.add(createPaginationFooter(), BorderLayout.SOUTH);

        return tableCard;
    }

    private JPanel createActionFeedbackBanner() {
        actionFeedbackBanner = new JPanel(new BorderLayout(AppTheme.SPACING_SM, 0));
        actionFeedbackBanner.setBackground(AppTheme.SUCCESS_BG);
        actionFeedbackBanner.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, AppTheme.BORDER),
                BorderFactory.createEmptyBorder(8, AppTheme.SPACING_MD, 8, AppTheme.SPACING_MD)
        ));
        actionFeedbackLabel = new JLabel("");
        actionFeedbackLabel.setFont(AppTheme.FONT_CAPTION_BOLD);
        actionFeedbackLabel.setForeground(AppTheme.SUCCESS);

        JButton dismissBtn = new JButton("Đóng");
        dismissBtn.setFont(AppTheme.FONT_CAPTION);
        dismissBtn.setForeground(AppTheme.TEXT_SECONDARY);
        dismissBtn.setFocusPainted(false);
        dismissBtn.setBorderPainted(false);
        dismissBtn.setContentAreaFilled(false);
        dismissBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        dismissBtn.addActionListener(e -> clearActionFeedback());

        actionFeedbackBanner.add(actionFeedbackLabel, BorderLayout.CENTER);
        actionFeedbackBanner.add(dismissBtn, BorderLayout.EAST);
        actionFeedbackBanner.setVisible(false);
        return actionFeedbackBanner;
    }

    public String getLastActionFeedback() {
        return lastActionFeedback;
    }

    private void showActionFeedback(String message, boolean error) {
        lastActionFeedback = message != null ? message : "";
        if (actionFeedbackBanner == null || actionFeedbackLabel == null) {
            return;
        }
        if (lastActionFeedback.isBlank()) {
            actionFeedbackBanner.setVisible(false);
            return;
        }
        actionFeedbackBanner.setBackground(error ? AppTheme.DANGER_BG : AppTheme.SUCCESS_BG);
        actionFeedbackLabel.setForeground(error ? AppTheme.DANGER : AppTheme.SUCCESS);
        actionFeedbackLabel.setText(lastActionFeedback);
        actionFeedbackBanner.setVisible(true);
        actionFeedbackBanner.revalidate();
        actionFeedbackBanner.repaint();
    }

    private void clearActionFeedback() {
        lastActionFeedback = "";
        if (actionFeedbackBanner != null) {
            actionFeedbackBanner.setVisible(false);
        }
    }

    private JPanel createFilterToolbar() {
        JPanel toolbar = new JPanel(new GridBagLayout());
        toolbar.setBackground(AppTheme.SURFACE_CARD);
        toolbar.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, AppTheme.BORDER),
                BorderFactory.createEmptyBorder(
                        AppTheme.SPACING_MD - 2,
                        AppTheme.SPACING_MD,
                        AppTheme.SPACING_MD - 2,
                        AppTheme.SPACING_MD
                )
        ));

        // Search input field (live filtering by fullName or username)
        searchField = new JTextField();
        searchField.setFont(AppTheme.FONT_BODY);
        searchField.setForeground(AppTheme.TEXT_PRIMARY);
        searchField.setPreferredSize(new Dimension(210, AppTheme.CONTROL_HEIGHT));
        searchField.setMinimumSize(new Dimension(140, AppTheme.CONTROL_HEIGHT));
        searchField.putClientProperty("JTextField.placeholderText", "Tìm theo tên hoặc tên đăng nhập...");
        searchField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                onSearchChanged();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                onSearchChanged();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                onSearchChanged();
            }
        });
        searchField.addActionListener(e -> {
            searchDebounceTimer.stop();
            currentPage = 1;
            loadOrFilterUsers();
        });

        // Account status filter dropdown (Hoạt động vs Đã khóa)
        accountStatusCombo = new JComboBox<>(ACCOUNT_STATUS_OPTIONS);
        accountStatusCombo.setFont(AppTheme.FONT_BODY);
        accountStatusCombo.setPreferredSize(new Dimension(118, AppTheme.CONTROL_HEIGHT));
        accountStatusCombo.setMinimumSize(new Dimension(110, AppTheme.CONTROL_HEIGHT));
        accountStatusCombo.setToolTipText("Lọc theo trạng thái khóa/mở của tài khoản");
        accountStatusCombo.addActionListener(e -> onFilterOrSortChanged());

        // Online presence filter dropdown (Trực tuyến vs Ngoại tuyến)
        presenceCombo = new JComboBox<>(PRESENCE_FILTER_OPTIONS);
        presenceCombo.setFont(AppTheme.FONT_BODY);
        presenceCombo.setPreferredSize(new Dimension(126, AppTheme.CONTROL_HEIGHT));
        presenceCombo.setMinimumSize(new Dimension(118, AppTheme.CONTROL_HEIGHT));
        presenceCombo.setToolTipText("Lọc theo trạng thái phiên kết nối trực tuyến/ngoại tuyến");
        presenceCombo.addActionListener(e -> onFilterOrSortChanged());

        // Sort dropdown
        sortCombo = new JComboBox<>(SORT_OPTIONS);
        sortCombo.setFont(AppTheme.FONT_BODY);
        sortCombo.setPreferredSize(new Dimension(116, AppTheme.CONTROL_HEIGHT));
        sortCombo.setMinimumSize(new Dimension(110, AppTheme.CONTROL_HEIGHT));
        sortCombo.setToolTipText("Sắp xếp danh sách theo họ tên hoặc ngày tạo");
        sortCombo.addActionListener(e -> onFilterOrSortChanged());

        // Refresh button (reloads fresh rows from PostgreSQL in live mode; resets filters in mock preview)
        refreshButton = AppTheme.createSecondaryButton("Làm mới", 88);
        refreshButton.addActionListener(e -> {
            if (liveServerMode) {
                refreshFromServer();
            } else {
                resetFilters();
            }
        });

        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridy = 0;

        // 0: Search field takes remaining width
        gbc.gridx = 0;
        gbc.weightx = 1.0;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.insets = new Insets(0, 0, 0, 8);
        toolbar.add(searchField, gbc);

        // 1-2: Account status label + combo
        JLabel accountLabel = new JLabel("Tài khoản:");
        accountLabel.setFont(AppTheme.FONT_CAPTION_BOLD);
        accountLabel.setForeground(AppTheme.TEXT_SECONDARY);
        gbc.gridx = 1;
        gbc.weightx = 0.0;
        gbc.fill = GridBagConstraints.NONE;
        gbc.insets = new Insets(0, 2, 0, 4);
        toolbar.add(accountLabel, gbc);

        gbc.gridx = 2;
        gbc.insets = new Insets(0, 0, 0, 8);
        toolbar.add(accountStatusCombo, gbc);

        // 3-4: Presence label + combo
        JLabel presenceLabel = new JLabel("Phiên:");
        presenceLabel.setFont(AppTheme.FONT_CAPTION_BOLD);
        presenceLabel.setForeground(AppTheme.TEXT_SECONDARY);
        gbc.gridx = 3;
        gbc.insets = new Insets(0, 2, 0, 4);
        toolbar.add(presenceLabel, gbc);

        gbc.gridx = 4;
        gbc.insets = new Insets(0, 0, 0, 8);
        toolbar.add(presenceCombo, gbc);

        // 5-6: Sort label + combo
        JLabel sortLabel = new JLabel("Sắp xếp:");
        sortLabel.setFont(AppTheme.FONT_CAPTION_BOLD);
        sortLabel.setForeground(AppTheme.TEXT_SECONDARY);
        gbc.gridx = 5;
        gbc.insets = new Insets(0, 2, 0, 4);
        toolbar.add(sortLabel, gbc);

        gbc.gridx = 6;
        gbc.insets = new Insets(0, 0, 0, 8);
        toolbar.add(sortCombo, gbc);

        // 7: Refresh button
        gbc.gridx = 7;
        gbc.insets = new Insets(0, 0, 0, 0);
        toolbar.add(refreshButton, gbc);

        return toolbar;
    }

    private void onSearchChanged() {
        if (suppressFilterEvents) {
            return;
        }
        if (liveServerMode) {
            searchDebounceTimer.restart();
        } else {
            currentPage = 1;
            applyMockFiltersAndSort();
        }
    }

    private void onFilterOrSortChanged() {
        if (suppressFilterEvents) {
            return;
        }
        searchDebounceTimer.stop();
        currentPage = 1;
        loadOrFilterUsers();
    }

    public void refreshFromServer() {
        searchDebounceTimer.stop();
        loadOrFilterUsers();
    }

    public void goToPage(int page) {
        if (page < 1 || page > totalPages || page == currentPage) {
            return;
        }
        searchDebounceTimer.stop();
        currentPage = page;
        loadOrFilterUsers();
    }

    public boolean isLiveLoadFinished() {
        return liveLoadFinished;
    }

    public int getLastTotalMatched() {
        return lastTotalMatched;
    }

    public int getLastSystemTotal() {
        return lastSystemTotal;
    }

    public int getCurrentPage() {
        return currentPage;
    }

    public int getTotalPages() {
        return totalPages;
    }

    public JTable getUserTable() {
        return userTable;
    }

    public JTextField getSearchField() {
        return searchField;
    }

    public JComboBox<String> getAccountStatusCombo() {
        return accountStatusCombo;
    }

    public JComboBox<String> getPresenceCombo() {
        return presenceCombo;
    }

    public JComboBox<String> getSortCombo() {
        return sortCombo;
    }

    public JButton getRefreshButton() {
        return refreshButton;
    }

    public JLabel getRecordCountLabel() {
        return recordCountLabel;
    }

    private void resetFilters() {
        suppressFilterEvents = true;
        try {
            searchField.setText("");
            accountStatusCombo.setSelectedIndex(0);
            presenceCombo.setSelectedIndex(0);
            sortCombo.setSelectedIndex(0);
            currentPage = 1;
        } finally {
            suppressFilterEvents = false;
        }
        loadOrFilterUsers();
    }

    private void loadOrFilterUsers() {
        if (liveServerMode) {
            loadUsersFromServer();
        } else {
            applyMockFiltersAndSort();
        }
    }

    private void loadUsersFromServer() {
        final long reqId = loadSequence.incrementAndGet();
        liveLoadFinished = false;
        final String keyword = searchField != null ? searchField.getText().trim() : "";
        final String statusFilter = mapAccountStatusToProtocol(
                accountStatusCombo != null ? (String) accountStatusCombo.getSelectedItem() : ACCOUNT_STATUS_OPTIONS[0]
        );
        final String presenceFilter = mapPresenceToProtocol(
                presenceCombo != null ? (String) presenceCombo.getSelectedItem() : PRESENCE_FILTER_OPTIONS[0]
        );
        final String sortBy = mapSortToProtocol(
                sortCombo != null ? (String) sortCombo.getSelectedItem() : SORT_OPTIONS[0]
        );
        final int requestedPage = Math.max(1, currentPage);

        if (refreshButton != null) {
            refreshButton.setEnabled(false);
        }
        if (recordCountLabel != null) {
            recordCountLabel.setForeground(AppTheme.TEXT_SECONDARY);
            recordCountLabel.setText("Đang tải danh sách người dùng từ PostgreSQL...");
        }

        new SwingWorker<DirectMessageTcpClient.AdminUserListPayload, Void>() {
            @Override
            protected DirectMessageTcpClient.AdminUserListPayload doInBackground() throws Exception {
                return tcpClient.fetchAdminUsers(
                        keyword,
                        statusFilter,
                        presenceFilter,
                        sortBy,
                        requestedPage,
                        DEFAULT_PAGE_SIZE
                );
            }

            @Override
            protected void done() {
                if (reqId != loadSequence.get()) {
                    return;
                }
                if (refreshButton != null) {
                    refreshButton.setEnabled(true);
                }
                try {
                    DirectMessageTcpClient.AdminUserListPayload payload = get();
                    List<User> mapped = new ArrayList<>(payload.users().size());
                    for (DirectMessageTcpClient.AdminUserItemPayload item : payload.users()) {
                        mapped.add(toAdminUser(item));
                    }
                    currentPage = payload.page();
                    totalPages = Math.max(1, payload.totalPages());
                    lastTotalMatched = payload.totalMatched();
                    lastSystemTotal = payload.systemTotal();

                    int offset = (currentPage - 1) * payload.pageSize();
                    tableModel.setUsers(mapped, offset);
                    if (tableModel.getRowCount() > 0) {
                        userTable.setRowSelectionInterval(0, 0);
                    }
                    if (totalCard != null) {
                        totalCard.setCount(payload.systemTotal());
                        onlineCard.setCount(payload.systemOnline());
                        offlineCard.setCount(payload.systemOffline());
                        lockedCard.setCount(payload.systemLocked());
                    }
                    updateFooterAndPagination(mapped.size(), offset, payload.totalMatched(), payload.systemTotal());
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    showLoadError("Yêu cầu tải danh sách người dùng bị gián đoạn.");
                } catch (ExecutionException ex) {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    String msg = (cause.getMessage() == null || cause.getMessage().isBlank())
                            ? "Không thể tải danh sách người dùng từ máy chủ TCP."
                            : cause.getMessage();
                    showLoadError(msg);
                } finally {
                    liveLoadFinished = true;
                }
            }
        }.execute();
    }

    private void showLoadError(String message) {
        if (recordCountLabel != null) {
            recordCountLabel.setForeground(AppTheme.DANGER);
            recordCountLabel.setText("Lỗi tải dữ liệu: " + message);
        }
    }

    private static String mapAccountStatusToProtocol(String uiLabel) {
        if ("Hoạt động".equals(uiLabel)) {
            return "ACTIVE";
        }
        if ("Đã khóa".equals(uiLabel)) {
            return "LOCKED";
        }
        return "ALL";
    }

    private static String mapPresenceToProtocol(String uiLabel) {
        if ("Trực tuyến".equals(uiLabel)) {
            return "ONLINE";
        }
        if ("Ngoại tuyến".equals(uiLabel)) {
            return "OFFLINE";
        }
        return "ALL";
    }

    private static String mapSortToProtocol(String uiLabel) {
        if ("Mới nhất".equals(uiLabel)) {
            return "CREATED_DESC";
        }
        if ("Tên A–Z".equals(uiLabel)) {
            return "NAME_ASC";
        }
        if ("Tên Z–A".equals(uiLabel)) {
            return "NAME_DESC";
        }
        return "CREATED_ASC";
    }

    private static User toAdminUser(DirectMessageTcpClient.AdminUserItemPayload item) {
        LocalDate dob = parseIsoDate(item.dateOfBirth());
        LocalDate createdDate = parseCreatedDate(item.createdAt());
        String genderLabel = switch (item.gender() == null ? "" : item.gender().strip().toUpperCase(Locale.ROOT)) {
            case "MALE" -> "Nam";
            case "FEMALE" -> "Nữ";
            default -> "Khác";
        };
        return new User(
                item.id(),
                item.username(),
                item.fullName(),
                item.address() == null ? "" : item.address(),
                dob,
                genderLabel,
                item.email(),
                createdDate,
                item.online(),
                item.locked()
        );
    }

    private static LocalDate parseIsoDate(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(raw.strip().substring(0, Math.min(10, raw.strip().length())));
        } catch (Exception ignored) {
            return null;
        }
    }

    private static LocalDate parseCreatedDate(String raw) {
        if (raw == null || raw.isBlank()) {
            return LocalDate.now();
        }
        String trimmed = raw.strip();
        try {
            return LocalDateTime.parse(trimmed).toLocalDate();
        } catch (Exception ignored) {
            LocalDate dateOnly = parseIsoDate(trimmed);
            return dateOnly != null ? dateOnly : LocalDate.now();
        }
    }

    private void applyMockFiltersAndSort() {
        String keyword = searchField != null ? searchField.getText().trim().toLowerCase(Locale.ROOT) : "";
        String accountFilter = accountStatusCombo != null
                ? (String) accountStatusCombo.getSelectedItem()
                : ACCOUNT_STATUS_OPTIONS[0];
        String presenceFilter = presenceCombo != null
                ? (String) presenceCombo.getSelectedItem()
                : PRESENCE_FILTER_OPTIONS[0];
        String sortOption = sortCombo != null
                ? (String) sortCombo.getSelectedItem()
                : SORT_OPTIONS[0];

        List<User> filtered = new ArrayList<>();
        for (User u : userRepository.getUsers()) {
            if (!keyword.isEmpty()) {
                boolean matchesName = u.getFullName().toLowerCase(Locale.ROOT).contains(keyword);
                boolean matchesUser = u.getUsername().toLowerCase(Locale.ROOT).contains(keyword);
                if (!matchesName && !matchesUser) {
                    continue;
                }
            }
            if ("Hoạt động".equals(accountFilter) && u.isLocked()) {
                continue;
            }
            if ("Đã khóa".equals(accountFilter) && !u.isLocked()) {
                continue;
            }
            if ("Trực tuyến".equals(presenceFilter) && !u.isOnline()) {
                continue;
            }
            if ("Ngoại tuyến".equals(presenceFilter) && u.isOnline()) {
                continue;
            }
            filtered.add(u);
        }

        Collator viCollator = Collator.getInstance(Locale.of("vi", "VN"));
        Comparator<User> comparator = switch (sortOption != null ? sortOption : SORT_OPTIONS[0]) {
            case "Tên A–Z" -> (a, b) -> {
                int cmp = viCollator.compare(a.getFullName(), b.getFullName());
                return cmp != 0 ? cmp : Long.compare(a.getId(), b.getId());
            };
            case "Tên Z–A" -> (a, b) -> {
                int cmp = viCollator.compare(b.getFullName(), a.getFullName());
                return cmp != 0 ? cmp : Long.compare(a.getId(), b.getId());
            };
            case "Mới nhất" -> Comparator.comparing(User::getCreatedAt).reversed()
                    .thenComparing(Comparator.comparingLong(User::getId).reversed());
            case "Cũ nhất" -> Comparator.comparing(User::getCreatedAt)
                    .thenComparingLong(User::getId);
            default -> Comparator.comparingLong(User::getId);
        };
        filtered.sort(comparator);

        int systemTotal = userRepository.getTotalCount();
        lastTotalMatched = filtered.size();
        lastSystemTotal = systemTotal;
        totalPages = Math.max(1, (int) Math.ceil((double) filtered.size() / DEFAULT_PAGE_SIZE));
        currentPage = Math.min(Math.max(1, currentPage), totalPages);
        int offset = Math.min((currentPage - 1) * DEFAULT_PAGE_SIZE, filtered.size());
        int toIndex = Math.min(offset + DEFAULT_PAGE_SIZE, filtered.size());
        List<User> pageSlice = filtered.subList(offset, toIndex);

        tableModel.setUsers(pageSlice, offset);
        if (tableModel.getRowCount() > 0) {
            userTable.setRowSelectionInterval(0, 0);
        }

        if (totalCard != null) {
            totalCard.setCount(systemTotal);
            onlineCard.setCount(userRepository.getActiveOnlineCount());
            offlineCard.setCount(userRepository.getOfflineCount());
            lockedCard.setCount(userRepository.getLockedCount());
        }
        updateFooterAndPagination(pageSlice.size(), offset, filtered.size(), systemTotal);
        liveLoadFinished = true;
    }

    private void updateFooterAndPagination(int displayedCount, int offset, int totalMatched, int systemTotal) {
        if (recordCountLabel != null) {
            recordCountLabel.setForeground(AppTheme.TEXT_SECONDARY);
            if (totalMatched == 0) {
                recordCountLabel.setText("Không tìm thấy người dùng phù hợp (Tổng hệ thống: " + systemTotal + ")");
            } else {
                int from = offset + 1;
                int to = offset + displayedCount;
                if (totalMatched == systemTotal) {
                    recordCountLabel.setText(
                            "Hiển thị " + from + "–" + to + " trên tổng số " + totalMatched
                                    + " người dùng  •  Trang " + currentPage + " / " + totalPages
                    );
                } else {
                    recordCountLabel.setText(
                            "Hiển thị " + from + "–" + to + " trên " + totalMatched
                                    + " kết quả (Tổng hệ thống: " + systemTotal + ")  •  Trang "
                                    + currentPage + " / " + totalPages
                    );
                }
            }
        }
        rebuildPaginationButtons();
    }

    private void rebuildPaginationButtons() {
        if (paginationButtonsPanel == null) {
            return;
        }
        paginationButtonsPanel.removeAll();

        JButton prevBtn = createPageButton("« Trước", false, 72);
        prevBtn.setEnabled(currentPage > 1);
        prevBtn.addActionListener(e -> goToPage(currentPage - 1));
        paginationButtonsPanel.add(prevBtn);

        int maxVisiblePages = 5;
        int startPage = Math.max(1, currentPage - 2);
        int endPage = Math.min(totalPages, startPage + maxVisiblePages - 1);
        startPage = Math.max(1, endPage - maxVisiblePages + 1);

        for (int p = startPage; p <= endPage; p++) {
            final int targetPage = p;
            JButton pageBtn = createPageButton(String.valueOf(p), p == currentPage, 34);
            pageBtn.addActionListener(e -> goToPage(targetPage));
            paginationButtonsPanel.add(pageBtn);
        }

        JButton nextBtn = createPageButton("Sau »", false, 68);
        nextBtn.setEnabled(currentPage < totalPages);
        nextBtn.addActionListener(e -> goToPage(currentPage + 1));
        paginationButtonsPanel.add(nextBtn);

        paginationButtonsPanel.revalidate();
        paginationButtonsPanel.repaint();
    }

    private JScrollPane createTableScrollPane() {
        configureTableAppearance();

        JScrollPane scrollPane = new JScrollPane(userTable);
        scrollPane.setBorder(BorderFactory.createEmptyBorder());
        scrollPane.getViewport().setBackground(AppTheme.SURFACE_CARD);
        return scrollPane;
    }

    private void configureTableAppearance() {
        AppTheme.configureSharedTable(userTable);

        DefaultTableCellRenderer headerRenderer = new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(
                    JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column
            ) {
                JLabel label = (JLabel) super.getTableCellRendererComponent(
                        table, value, isSelected, hasFocus, row, column
                );
                label.setFont(AppTheme.FONT_CAPTION_BOLD);
                label.setForeground(AppTheme.TEXT_PRIMARY);
                label.setBackground(AppTheme.SURFACE_CARD);
                if (column == UserTableModel.COL_INDEX
                        || column == UserTableModel.COL_CREATED_AT
                        || column == UserTableModel.COL_STATUS
                        || column == UserTableModel.COL_ACTIONS) {
                    label.setHorizontalAlignment(SwingConstants.CENTER);
                    label.setBorder(BorderFactory.createEmptyBorder(0, 6, 0, 6));
                } else {
                    label.setHorizontalAlignment(SwingConstants.LEFT);
                    label.setBorder(BorderFactory.createEmptyBorder(0, 12, 0, 8));
                }
                return label;
            }
        };
        for (int i = 0; i < userTable.getColumnCount(); i++) {
            userTable.getColumnModel().getColumn(i).setHeaderRenderer(headerRenderer);
        }

        DefaultTableCellRenderer centerCellRenderer = createPaddedRenderer(SwingConstants.CENTER, AppTheme.FONT_BODY, AppTheme.TEXT_SECONDARY);
        DefaultTableCellRenderer usernameRenderer = createPaddedRenderer(SwingConstants.LEFT, AppTheme.FONT_BODY, AppTheme.TEXT_PRIMARY);
        DefaultTableCellRenderer boldNameRenderer = createPaddedRenderer(SwingConstants.LEFT, AppTheme.FONT_BODY_BOLD, AppTheme.TEXT_PRIMARY);
        DefaultTableCellRenderer emailRenderer = createPaddedRenderer(SwingConstants.LEFT, AppTheme.FONT_BODY, AppTheme.TEXT_SECONDARY);

        TableColumnModel columnModel = userTable.getColumnModel();
        columnModel.getColumn(UserTableModel.COL_INDEX).setCellRenderer(centerCellRenderer);
        columnModel.getColumn(UserTableModel.COL_USERNAME).setCellRenderer(usernameRenderer);
        columnModel.getColumn(UserTableModel.COL_FULL_NAME).setCellRenderer(boldNameRenderer);
        columnModel.getColumn(UserTableModel.COL_EMAIL).setCellRenderer(emailRenderer);
        columnModel.getColumn(UserTableModel.COL_CREATED_AT).setCellRenderer(centerCellRenderer);
        columnModel.getColumn(UserTableModel.COL_STATUS).setCellRenderer(new DualStatusBadgeCellRenderer());
        columnModel.getColumn(UserTableModel.COL_ACTIONS).setCellRenderer(new ActionControlCellRenderer());

        columnModel.getColumn(UserTableModel.COL_INDEX).setMinWidth(38);
        columnModel.getColumn(UserTableModel.COL_INDEX).setPreferredWidth(42);
        columnModel.getColumn(UserTableModel.COL_INDEX).setMaxWidth(48);

        columnModel.getColumn(UserTableModel.COL_USERNAME).setMinWidth(100);
        columnModel.getColumn(UserTableModel.COL_USERNAME).setPreferredWidth(120);

        columnModel.getColumn(UserTableModel.COL_FULL_NAME).setMinWidth(132);
        columnModel.getColumn(UserTableModel.COL_FULL_NAME).setPreferredWidth(158);

        columnModel.getColumn(UserTableModel.COL_EMAIL).setMinWidth(114);
        columnModel.getColumn(UserTableModel.COL_EMAIL).setPreferredWidth(185);

        columnModel.getColumn(UserTableModel.COL_CREATED_AT).setMinWidth(86);
        columnModel.getColumn(UserTableModel.COL_CREATED_AT).setPreferredWidth(94);
        columnModel.getColumn(UserTableModel.COL_CREATED_AT).setMaxWidth(106);

        columnModel.getColumn(UserTableModel.COL_STATUS).setMinWidth(156);
        columnModel.getColumn(UserTableModel.COL_STATUS).setPreferredWidth(164);
        columnModel.getColumn(UserTableModel.COL_STATUS).setMaxWidth(180);

        columnModel.getColumn(UserTableModel.COL_ACTIONS).setMinWidth(148);
        columnModel.getColumn(UserTableModel.COL_ACTIONS).setPreferredWidth(152);
        columnModel.getColumn(UserTableModel.COL_ACTIONS).setMaxWidth(164);

        if (tableModel.getRowCount() > 0) {
            userTable.setRowSelectionInterval(0, 0);
        }

        userTable.addMouseMotionListener(new MouseMotionAdapter() {
            @Override
            public void mouseMoved(MouseEvent e) {
                int col = userTable.columnAtPoint(e.getPoint());
                if (col == UserTableModel.COL_ACTIONS) {
                    userTable.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                } else {
                    userTable.setCursor(Cursor.getDefaultCursor());
                }
            }
        });

        userTable.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                Point point = e.getPoint();
                int row = userTable.rowAtPoint(point);
                int col = userTable.columnAtPoint(point);
                if (row >= 0 && col == UserTableModel.COL_ACTIONS) {
                    userTable.setRowSelectionInterval(row, row);
                    Rectangle cellRect = userTable.getCellRect(row, col, false);
                    int relativeX = point.x - cellRect.x;
                    User selectedUser = getUserAtViewRow(row);
                    if (selectedUser != null) {
                        if (relativeX < cellRect.width * 0.42) {
                            openUserFormDialog(selectedUser);
                        } else {
                            showRowActionMenu(userTable, cellRect.x + 8, cellRect.y + cellRect.height, selectedUser);
                        }
                    }
                }
            }
        });
    }

    private DefaultTableCellRenderer createPaddedRenderer(int alignment, java.awt.Font font, Color textColor) {
        return new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(
                    JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column
            ) {
                JLabel label = (JLabel) super.getTableCellRendererComponent(
                        table, value, isSelected, hasFocus, row, column
                );
                label.setFont(font);
                label.setHorizontalAlignment(alignment);
                label.setForeground(textColor);
                label.setBackground(isSelected ? AppTheme.PRIMARY_SOFT_BG : AppTheme.SURFACE_CARD);
                if (alignment == SwingConstants.CENTER) {
                    label.setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8));
                } else {
                    label.setBorder(BorderFactory.createEmptyBorder(0, 12, 0, 8));
                }
                return label;
            }
        };
    }

    private void showRowActionMenu(Component invoker, int x, int y, User user) {
        JPopupMenu actionMenu = new JPopupMenu();
        actionMenu.setBorder(BorderFactory.createLineBorder(AppTheme.BORDER, 1));

        JMenuItem editItem = createActionMenuItem("Sửa thông tin");
        editItem.addActionListener(e -> openUserFormDialog(user));

        JMenuItem deleteItem = createActionMenuItem("Xóa tài khoản");
        deleteItem.setForeground(AppTheme.DANGER);
        deleteItem.addActionListener(e -> openDeleteConfirmDialog(user));

        String lockLabel = user.isLocked() ? "Mở khóa tài khoản" : "Khóa tài khoản";
        JMenuItem lockToggleItem = createActionMenuItem(lockLabel);
        lockToggleItem.addActionListener(e -> openLockToggleConfirmDialog(user));

        JMenuItem changePasswordItem = createActionMenuItem("Đổi mật khẩu");
        changePasswordItem.addActionListener(e -> openPasswordUpdateDialog(user));

        JMenuItem resetPasswordEmailItem = createActionMenuItem("Khởi tạo lại mật khẩu (gửi email)");
        resetPasswordEmailItem.addActionListener(e -> openResetPasswordEmailDialog(user));

        JMenuItem loginHistoryItem = createActionMenuItem("Lịch sử đăng nhập");
        loginHistoryItem.addActionListener(e -> openUserLoginHistoryDialog(user));

        JMenuItem friendListItem = createActionMenuItem("Danh sách bạn bè");
        friendListItem.addActionListener(e -> openUserFriendsDialog(user));

        actionMenu.add(editItem);
        actionMenu.add(deleteItem);
        actionMenu.addSeparator();
        actionMenu.add(lockToggleItem);
        actionMenu.add(changePasswordItem);
        actionMenu.add(resetPasswordEmailItem);
        actionMenu.addSeparator();
        actionMenu.add(loginHistoryItem);
        actionMenu.add(friendListItem);

        actionMenu.show(invoker, x, y);
    }

    private JMenuItem createActionMenuItem(String label) {
        JMenuItem item = new JMenuItem(label);
        item.setFont(AppTheme.FONT_BODY);
        item.setForeground(AppTheme.TEXT_PRIMARY);
        item.setBorder(BorderFactory.createEmptyBorder(6, 12, 6, 16));
        return item;
    }

    private JPanel createPaginationFooter() {
        JPanel footer = new JPanel(new BorderLayout());
        footer.setBackground(AppTheme.SURFACE_CARD);
        footer.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, AppTheme.BORDER),
                BorderFactory.createEmptyBorder(
                        AppTheme.SPACING_SM + 2,
                        AppTheme.SPACING_MD,
                        AppTheme.SPACING_SM + 2,
                        AppTheme.SPACING_MD
                )
        ));

        recordCountLabel = new JLabel(liveServerMode
                ? "Đang tải danh sách người dùng từ PostgreSQL..."
                : "Hiển thị 1–" + Math.min(DEFAULT_PAGE_SIZE, userRepository.getTotalCount())
                        + " trên tổng số " + userRepository.getTotalCount() + " người dùng");
        recordCountLabel.setFont(AppTheme.FONT_CAPTION);
        recordCountLabel.setForeground(AppTheme.TEXT_SECONDARY);

        paginationButtonsPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        paginationButtonsPanel.setOpaque(false);

        footer.add(recordCountLabel, BorderLayout.WEST);
        footer.add(paginationButtonsPanel, BorderLayout.EAST);
        return footer;
    }

    private JButton createPageButton(String label, boolean active, int width) {
        return new JButton(label) {
            {
                setFont(active ? AppTheme.FONT_CAPTION_BOLD : AppTheme.FONT_CAPTION);
                setForeground(active ? AppTheme.SURFACE_CARD : AppTheme.TEXT_PRIMARY);
                setFocusPainted(false);
                setBorderPainted(false);
                setContentAreaFilled(false);
                setOpaque(false);
                setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                setPreferredSize(new Dimension(width, 32));
                setMargin(new Insets(0, 4, 0, 4));
            }

            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                if (active) {
                    g2.setColor(AppTheme.PRIMARY);
                    g2.fillRoundRect(0, 0, getWidth(), getHeight(), 8, 8);
                } else {
                    g2.setColor(isEnabled() ? AppTheme.SURFACE_CARD : AppTheme.PAGE_BG);
                    g2.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 8, 8);
                    g2.setColor(AppTheme.BORDER);
                    g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 8, 8);
                }
                g2.dispose();
                super.paintComponent(g);
            }
        };
    }

    private JButton createPrimaryActionButton(String text) {
        return AppTheme.createPrimaryButton(text, 176);
    }

    public UserFormDialog createAddUserDialog() {
        Window owner = SwingUtilities.getWindowAncestor(this);
        if (liveServerMode) {
            return new UserFormDialog(
                    owner,
                    (username, fullName, email, password, confirmPassword, address, dobText, gender) ->
                            tcpClient.createAdminUser(
                                    username,
                                    fullName,
                                    email,
                                    password,
                                    confirmPassword,
                                    address,
                                    dobText,
                                    gender
                            ),
                    this::refreshFromServer
            );
        }
        return new UserFormDialog(
                owner,
                null,
                (username, fullName, address, dateOfBirth, gender, email) -> {
                    userRepository.addUser(username, fullName, address, dateOfBirth, gender, email);
                    loadOrFilterUsers();
                }
        );
    }

    /**
     * Resolves the {@link User} at the given Swing table view row using
     * {@link JTable#convertRowIndexToModel(int)} so sorting or filtering can never
     * target the wrong persistent account.
     */
    public User getUserAtViewRow(int viewRow) {
        if (viewRow < 0 || viewRow >= userTable.getRowCount()) {
            return null;
        }
        int modelRow = userTable.convertRowIndexToModel(viewRow);
        return tableModel.getUserAt(modelRow);
    }

    public UserFormDialog createEditUserDialog(User existingUser) {
        if (existingUser == null) {
            return createAddUserDialog();
        }
        Window owner = SwingUtilities.getWindowAncestor(this);
        if (liveServerMode) {
            return new UserFormDialog(
                    owner,
                    existingUser,
                    (userId, fullName, email, address, dobText, gender) ->
                            tcpClient.updateAdminUser(userId, fullName, email, address, dobText, gender),
                    this::refreshFromServer
            );
        }
        return new UserFormDialog(
                owner,
                existingUser,
                (username, fullName, address, dateOfBirth, gender, email) -> {
                    userRepository.updateUser(
                            existingUser.getId(),
                            username,
                            fullName,
                            address,
                            dateOfBirth,
                            gender,
                            email
                    );
                    loadOrFilterUsers();
                }
        );
    }

    private void openUserFormDialog(User existingUser) {
        if (existingUser == null) {
            createAddUserDialog().setVisible(true);
            return;
        }
        createEditUserDialog(existingUser).setVisible(true);
    }

    public ConfirmActionDialog createDeleteUserDialog(User user) {
        Window owner = SwingUtilities.getWindowAncestor(this);
        if (liveServerMode) {
            return ConfirmActionDialog.createLiveDeleteUserDialog(
                    owner,
                    user,
                    () -> tcpClient.deleteAdminUser(user.getId()).message(),
                    summaryMessage -> {
                        showActionFeedback(summaryMessage, false);
                        refreshFromServer();
                    }
            );
        }
        return new ConfirmActionDialog(
                owner,
                "Xác nhận xóa người dùng",
                "Xóa tài khoản người dùng?",
                "Tài khoản sẽ được đánh dấu xóa mềm (deleted_at) và ẩn khỏi danh sách hiện hành. Dữ liệu thống kê lịch sử vẫn được bảo toàn.",
                user,
                "Xác nhận xóa",
                AppTheme.DANGER
        );
    }

    private void openDeleteConfirmDialog(User user) {
        if (user == null) {
            return;
        }
        if (liveServerMode) {
            createDeleteUserDialog(user).setVisible(true);
            return;
        }
        Window owner = SwingUtilities.getWindowAncestor(this);
        if (ConfirmActionDialog.showDeleteUserConfirm(owner, user)) {
            userRepository.deleteUser(user.getId());
            loadOrFilterUsers();
        }
    }

    public ConfirmActionDialog createLockToggleDialog(User user) {
        Window owner = SwingUtilities.getWindowAncestor(this);
        boolean nextLocked = !user.isLocked();
        if (liveServerMode) {
            return ConfirmActionDialog.createLiveLockToggleDialog(
                    owner,
                    user,
                    () -> tcpClient.setAdminUserLocked(user.getId(), nextLocked).message(),
                    summaryMessage -> {
                        showActionFeedback(summaryMessage, false);
                        refreshFromServer();
                    }
            );
        }
        boolean willLock = !user.isLocked();
        return new ConfirmActionDialog(
                owner,
                willLock ? "Xác nhận khóa tài khoản" : "Xác nhận mở khóa tài khoản",
                willLock ? "Khóa tài khoản người dùng?" : "Mở khóa tài khoản người dùng?",
                willLock
                        ? "Người dùng bị khóa sẽ không thể đăng nhập hoặc gửi tin nhắn mới cho đến khi được quản trị viên mở khóa."
                        : "Tài khoản sẽ được khôi phục trạng thái Hoạt động và có thể đăng nhập trở lại bình thường.",
                user,
                willLock ? "Khóa tài khoản" : "Mở khóa tài khoản",
                willLock ? AppTheme.WARNING : AppTheme.SUCCESS
        );
    }

    private void openLockToggleConfirmDialog(User user) {
        if (user == null) {
            return;
        }
        if (liveServerMode) {
            createLockToggleDialog(user).setVisible(true);
            return;
        }
        Window owner = SwingUtilities.getWindowAncestor(this);
        if (ConfirmActionDialog.showLockToggleConfirm(owner, user)) {
            userRepository.toggleLockUser(user.getId());
            loadOrFilterUsers();
        }
    }

    public PasswordUpdateDialog createPasswordUpdateDialog(User user) {
        Window owner = SwingUtilities.getWindowAncestor(this);
        if (liveServerMode) {
            return new PasswordUpdateDialog(
                    owner,
                    user,
                    (userId, newPassword, confirmNewPassword) ->
                            tcpClient.updateAdminUserPassword(userId, newPassword, confirmNewPassword),
                    summaryMessage -> showActionFeedback(summaryMessage, false)
            );
        }
        return new PasswordUpdateDialog(owner, user);
    }

    private void openPasswordUpdateDialog(User user) {
        if (user == null) {
            return;
        }
        createPasswordUpdateDialog(user).setVisible(true);
    }

    public ConfirmActionDialog createResetPasswordEmailDialog(User user) {
        Window owner = SwingUtilities.getWindowAncestor(this);
        if (liveServerMode) {
            return ConfirmActionDialog.createLiveResetPasswordEmailDialog(
                    owner,
                    user,
                    () -> tcpClient.resetAdminUserPassword(user.getId()),
                    summaryMessage -> {
                        showActionFeedback(summaryMessage, false);
                        refreshFromServer();
                    }
            );
        }
        String emailDisplay = (user != null && user.getEmail() != null && !user.getEmail().isBlank())
                ? user.getEmail()
                : "(chưa có email)";
        return new ConfirmActionDialog(
                owner,
                "Khởi tạo lại mật khẩu (gửi email)",
                "Khởi tạo mật khẩu ngẫu nhiên và gửi email?",
                "Chế độ xem trước: hệ thống sẽ tạo mật khẩu ngẫu nhiên và gửi tới email " + emailDisplay
                        + " khi kết nối máy chủ TCP có cấu hình SMTP.",
                user,
                "Tạo & Gửi email",
                AppTheme.PRIMARY
        );
    }

    private void openResetPasswordEmailDialog(User user) {
        if (user == null) {
            return;
        }
        if (liveServerMode) {
            createResetPasswordEmailDialog(user).setVisible(true);
            return;
        }
        ConfirmActionDialog dialog = createResetPasswordEmailDialog(user);
        dialog.setVisible(true);
        if (dialog.isConfirmed()) {
            showActionFeedback(
                    "Mô phỏng: đã khởi tạo mật khẩu mới và gửi tới " + user.getEmail()
                            + " cho @" + user.getUsername() + ".",
                    false
            );
        }
    }

    public UserLoginHistoryDialog createUserLoginHistoryDialog(User user) {
        Window owner = SwingUtilities.getWindowAncestor(this);
        if (liveServerMode) {
            return new UserLoginHistoryDialog(
                    owner,
                    user,
                    (userId, sortOrder) -> LoginHistoryPanel.mapPayloadsToLoginRecords(
                            tcpClient.fetchAdminLoginHistory(userId, "", null, null, sortOrder).records()
                    )
            );
        }
        return new UserLoginHistoryDialog(
                owner,
                user,
                userRepository.getLoginHistoryForUser(user.getId())
        );
    }

    private void openUserLoginHistoryDialog(User user) {
        if (user == null) {
            return;
        }
        createUserLoginHistoryDialog(user).setVisible(true);
    }

    public UserFriendsDialog createUserFriendsDialog(User user) {
        Window owner = SwingUtilities.getWindowAncestor(this);
        if (liveServerMode) {
            return new UserFriendsDialog(
                    owner,
                    user,
                    userId -> {
                        List<DirectMessageTcpClient.AdminUserFriendPayload> payloads =
                                tcpClient.fetchAdminUserFriends(userId);
                        List<UserFriendRecord> mapped = new ArrayList<>(payloads.size());
                        for (DirectMessageTcpClient.AdminUserFriendPayload item : payloads) {
                            mapped.add(new UserFriendRecord(
                                    item.friendUserId(),
                                    item.friendUsername(),
                                    item.friendFullName(),
                                    item.friendEmail(),
                                    parseCreatedDate(item.friendshipCreatedAt()),
                                    item.friendLocked(),
                                    item.friendOnline()
                            ));
                        }
                        return mapped;
                    }
            );
        }
        return new UserFriendsDialog(
                owner,
                user,
                userRepository.getDirectFriendsForUser(user.getId())
        );
    }

    private void openUserFriendsDialog(User user) {
        if (user == null) {
            return;
        }
        createUserFriendsDialog(user).setVisible(true);
    }

    /**
     * Renders both Account Status ("Hoạt động" vs "Đã khóa") and Online Presence
     * ("Online" vs "Offline") as two distinct side-by-side badge pills.
     */
    private static final class DualStatusBadgeCellRenderer extends JPanel implements TableCellRenderer {

        private boolean locked = false;
        private boolean online = false;

        private DualStatusBadgeCellRenderer() {
            setOpaque(true);
        }

        @Override
        public Component getTableCellRendererComponent(
                JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column
        ) {
            setBackground(isSelected ? AppTheme.PRIMARY_SOFT_BG : AppTheme.SURFACE_CARD);
            if (value instanceof User u) {
                this.locked = u.isLocked();
                this.online = u.isOnline();
                setToolTipText(
                        "Trạng thái tài khoản: " + u.getAccountStatusLabel()
                                + " | Phiên kết nối: " + u.getPresenceStatusLabel()
                );
            }
            return this;
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setFont(AppTheme.FONT_CAPTION_BOLD);
            FontMetrics fm = g2.getFontMetrics();

            String acctText = locked ? "Đã khóa" : "Hoạt động";
            Color acctBg = locked ? AppTheme.DANGER_BG : AppTheme.PRIMARY_SOFT_BG;
            Color acctFg = locked ? AppTheme.DANGER : AppTheme.PRIMARY;

            String presText = online ? "Online" : "Offline";
            Color presBg = online ? AppTheme.SUCCESS_BG : AppTheme.NEUTRAL_BG;
            Color presFg = online ? AppTheme.SUCCESS : AppTheme.TEXT_SECONDARY;

            int badgeH = 24;
            int acctW = fm.stringWidth(acctText) + 16;
            int dotSize = 6;
            int dotGap = 5;
            int presW = dotSize + dotGap + fm.stringWidth(presText) + 16;
            int gap = 6;
            int totalW = acctW + gap + presW;

            int startX = (getWidth() - totalW) / 2;
            int y = (getHeight() - badgeH) / 2;
            int textY = y + ((badgeH - fm.getHeight()) / 2) + fm.getAscent();

            // Left pill: Account Status (Hoạt động / Đã khóa)
            g2.setColor(acctBg);
            g2.fillRoundRect(startX, y, acctW, badgeH, 12, 12);
            g2.setColor(acctFg);
            g2.drawString(acctText, startX + 8, textY);

            // Right pill: Online Presence (Online / Offline with status dot)
            int presX = startX + acctW + gap;
            g2.setColor(presBg);
            g2.fillRoundRect(presX, y, presW, badgeH, 12, 12);

            int dotX = presX + 8;
            int dotY = y + (badgeH - dotSize) / 2;
            g2.setColor(presFg);
            g2.fillOval(dotX, dotY, dotSize, dotSize);
            g2.drawString(presText, dotX + dotSize + dotGap, textY);

            g2.dispose();
        }
    }

    /**
     * Renders visible row action controls ("Sửa" and "Thao tác ▾") inside the "Thao tác" column.
     */
    private static final class ActionControlCellRenderer extends JPanel implements TableCellRenderer {

        private ActionControlCellRenderer() {
            setOpaque(true);
        }

        @Override
        public Component getTableCellRendererComponent(
                JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column
        ) {
            setBackground(isSelected ? AppTheme.PRIMARY_SOFT_BG : AppTheme.SURFACE_CARD);
            setToolTipText("Nhấn 'Sửa' hoặc 'Thao tác ▾' (Sửa, Xóa, Khóa/Mở khóa, Đổi mật khẩu, Lịch sử đăng nhập, Danh sách bạn bè)");
            return this;
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setFont(AppTheme.FONT_CAPTION_BOLD);
            FontMetrics fm = g2.getFontMetrics();

            String editText = "Sửa";
            String menuText = "Thao tác";

            int editW = fm.stringWidth(editText) + 16;
            int chevronSpace = 12;
            int menuW = fm.stringWidth(menuText) + 18 + chevronSpace;
            int gap = 6;
            int totalW = editW + gap + menuW;
            int pillH = 28;

            int startX = (getWidth() - totalW) / 2;
            int pillY = (getHeight() - pillH) / 2;
            int textBaseline = pillY + ((pillH - fm.getHeight()) / 2) + fm.getAscent();

            // "Sửa" pill
            g2.setColor(AppTheme.PRIMARY_SOFT_BG);
            g2.fillRoundRect(startX, pillY, editW, pillH, 8, 8);
            g2.setColor(AppTheme.PRIMARY);
            g2.drawRoundRect(startX, pillY, editW - 1, pillH - 1, 8, 8);
            g2.drawString(editText, startX + (editW - fm.stringWidth(editText)) / 2, textBaseline);

            // "Thao tác" + painted chevron pill
            int menuX = startX + editW + gap;
            g2.setColor(AppTheme.SURFACE_CARD);
            g2.fillRoundRect(menuX, pillY, menuW, pillH, 8, 8);
            g2.setColor(AppTheme.BORDER);
            g2.drawRoundRect(menuX, pillY, menuW - 1, pillH - 1, 8, 8);
            g2.setColor(AppTheme.TEXT_PRIMARY);
            int menuTextX = menuX + 9;
            g2.drawString(menuText, menuTextX, textBaseline);

            int cx = menuTextX + fm.stringWidth(menuText) + 6;
            int cy = pillY + (pillH / 2) - 1;
            g2.drawLine(cx, cy, cx + 3, cy + 3);
            g2.drawLine(cx + 3, cy + 3, cx + 6, cy);

            g2.dispose();
        }
    }
}
