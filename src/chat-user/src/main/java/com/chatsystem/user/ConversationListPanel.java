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

/** Searchable middle column of conversation cards. */
final class ConversationListPanel extends JPanel {
    final JTextField search = Ui.input("Tìm cuộc trò chuyện...");
    final JList<ChatData.Conversation> list = new JList<>() {
        public boolean getScrollableTracksViewportWidth() { return true; }
    };
    private final DefaultListModel<ChatData.Conversation> model = new DefaultListModel<>();
    private final List<ChatData.Conversation> conversations;
    private final Consumer<ChatData.Conversation> onSelect;
    private boolean groupsOnly;

    ConversationListPanel(Consumer<ChatData.Conversation> onSelect) {
        this(ChatData.CONVERSATIONS, onSelect);
    }

    ConversationListPanel(List<ChatData.Conversation> initialConversations, Consumer<ChatData.Conversation> onSelect) {
        super(new BorderLayout(0, 14));
        this.conversations = new ArrayList<>(
                initialConversations == null
                        ? ChatData.CONVERSATIONS
                        : initialConversations
        );
        this.onSelect = onSelect;
        setBackground(Ui.BG);
        setPreferredSize(new Dimension(295, 0));
        setMinimumSize(new Dimension(245, 0));
        JPanel heading = new JPanel(new BorderLayout(0, 14));
        heading.setOpaque(false);
        JPanel titles = new JPanel(new GridLayout(0, 1, 0, 6));
        titles.setOpaque(false);
        JLabel title = new JLabel("Trò chuyện");
        title.setFont(title.getFont().deriveFont(Font.BOLD, 24));
        JLabel subtitle = new JLabel("Danh sách cuộc trò chuyện");
        subtitle.setForeground(Ui.MUTED);
        titles.add(title); titles.add(subtitle);
        heading.add(titles, BorderLayout.NORTH);
        search.setPreferredSize(new Dimension(0, 44));
        heading.add(search, BorderLayout.SOUTH);
        add(heading, BorderLayout.NORTH);
        list.setModel(model);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setFixedCellHeight(96);
        list.setCellRenderer(new ConversationRenderer());
        list.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting() && list.getSelectedValue() != null) onSelect.accept(list.getSelectedValue());
        });
        JScrollPane scroll = new JScrollPane(list);
        scroll.setBorder(BorderFactory.createLineBorder(Ui.BORDER));
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        add(scroll);
        search.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { filter(); }
            public void removeUpdate(DocumentEvent e) { filter(); }
            public void changedUpdate(DocumentEvent e) { filter(); }
        });
        filter();
    }

    List<ChatData.Conversation> conversations() {
        return Collections.unmodifiableList(conversations);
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
        if (conversations.stream().filter(ChatData.Conversation::group).toList().equals(updated)) return;
        conversations.removeIf(ChatData.Conversation::group);
        conversations.addAll(updated);
        filter();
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
        if (groupsOnly == value && model.getSize() > 0) {
            return;
        }
        groupsOnly = value;
        filter();
    }

    void select(int index) {
        if (index < 0 || index >= conversations.size()) {
            return;
        }
        groupsOnly = false;
        search.setText("");
        filter();
        list.setSelectedValue(conversations.get(index), true);
    }

    boolean selectByUsernameOrName(String cleanTarget) {
        if (cleanTarget == null || cleanTarget.isBlank()) {
            return false;
        }
        for (int i = 0; i < conversations.size(); i++) {
            ChatData.Conversation c = conversations.get(i);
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
                if (nextPreview.equals(c.preview()) && nextTime.equals(c.time())) {
                    return;
                }
                ChatData.Conversation updated = new ChatData.Conversation(
                        c.username(), c.name(), c.initials(), c.color(),
                        nextPreview, nextTime, c.online(), c.group(), c.encrypted(), c.groupMembers()
                );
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

    private void filter() {
        ChatData.Conversation selected = list.getSelectedValue();
        String selectedUsername = selected != null ? selected.username() : null;
        String term = search.getText().strip().toLowerCase(Locale.ROOT);
        model.clear();
        ChatData.Conversation toReselect = null;
        for (var c : conversations) {
            if ((!groupsOnly || c.group()) && c.name().toLowerCase(Locale.ROOT).contains(term)) {
                model.addElement(c);
                if (selectedUsername != null && c.username().equalsIgnoreCase(selectedUsername)) {
                    toReselect = c;
                }
            }
        }
        if (toReselect != null) list.setSelectedValue(toReselect, true);
        else if (!model.isEmpty()) list.setSelectedIndex(0);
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
