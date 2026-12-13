package client;

import common.Protocol;
import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public class StartScreen extends JFrame {
    private record RoomEntry(int id, String title, String occupancy, boolean waiting) {
        boolean canJoin() { return waiting && "1/2".equals(occupancy); }

        @Override
        public String toString() {
            String state = canJoin() ? "입장 가능" : waiting ? "정원 마감" : "게임 중";
            return title + "   ·   " + occupancy + "명   ·   " + state;
        }
    }

    private final JTextField hostField = new JTextField("127.0.0.1", 10);
    private final JTextField portField;
    private final JTextField nameField = new JTextField("Player", 8);
    private final JButton listButton = new JButton("방 목록 보기");
    private final JButton quickButton = new JButton("게임 시작 (빠른 입장)");
    private final JButton joinButton = new JButton("선택한 방 입장");
    private final DefaultListModel<RoomEntry> roomModel = new DefaultListModel<>();
    private final JList<RoomEntry> rooms = new JList<>(roomModel);
    private final JLabel statusLabel = new JLabel("방 목록을 보려면 서버에 접속하세요.");
    private final NetworkClient network = NetworkClient.getInstance();
    private final Timer refreshTimer = new Timer(1500, e -> network.send(Protocol.ROOM_LIST));
    private boolean connected;
    private boolean connecting;
    private boolean joining;
    private boolean quickAfterConnect;

    public StartScreen() {
        this("5000");
    }

    private StartScreen(String initialPort) {
        portField = new JTextField(initialPort, 5);
        setTitle("Dice Clash - Start");
        setSize(700, 480);
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setLocationRelativeTo(null);
        setResizable(false);

        JPanel content = new JPanel(new BorderLayout(12, 12));
        content.setBorder(BorderFactory.createEmptyBorder(16, 16, 16, 16));
        content.setBackground(new Color(240, 242, 245));
        setContentPane(content);

        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
        controls.setOpaque(false);
        controls.add(new JLabel("서버"));
        controls.add(hostField);
        controls.add(new JLabel("포트"));
        controls.add(portField);
        controls.add(new JLabel("이름"));
        controls.add(nameField);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        actions.setOpaque(false);
        actions.add(listButton);
        quickButton.setBackground(new Color(40, 140, 230));
        quickButton.setForeground(Color.WHITE);
        actions.add(quickButton);

        JPanel connectionPanel = new JPanel(new BorderLayout(0, 5));
        connectionPanel.setOpaque(false);
        connectionPanel.add(controls, BorderLayout.NORTH);
        connectionPanel.add(actions, BorderLayout.SOUTH);
        content.add(connectionPanel, BorderLayout.NORTH);

        JPanel roomPanel = new JPanel(new BorderLayout(0, 8));
        roomPanel.setOpaque(false);
        JLabel heading = new JLabel("방 목록");
        heading.setFont(new Font("SansSerif", Font.BOLD, 16));
        roomPanel.add(heading, BorderLayout.NORTH);
        rooms.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        rooms.setFont(new Font("SansSerif", Font.PLAIN, 14));
        rooms.setFixedCellHeight(36);
        roomPanel.add(new JScrollPane(rooms), BorderLayout.CENTER);
        content.add(roomPanel, BorderLayout.CENTER);

        JPanel footer = new JPanel(new BorderLayout(12, 0));
        footer.setOpaque(false);
        footer.add(statusLabel, BorderLayout.CENTER);
        footer.add(joinButton, BorderLayout.EAST);
        content.add(footer, BorderLayout.SOUTH);

        rooms.addListSelectionListener(e -> updateControls());
        rooms.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent event) {
                if (event.getClickCount() != 2 || !SwingUtilities.isLeftMouseButton(event)) return;
                int index = rooms.locationToIndex(event.getPoint());
                if (index >= 0 && rooms.getCellBounds(index, index).contains(event.getPoint())) {
                    joinSelectedRoom();
                }
            }
        });
        joinButton.addActionListener(e -> joinSelectedRoom());
        listButton.addActionListener(e -> {
            if (connected) network.send(Protocol.ROOM_LIST);
            else connect(false);
        });
        quickButton.addActionListener(e -> {
            if (connected) requestRoom(Protocol.ROOM_QUICK_JOIN);
            else connect(true);
        });
        updateControls();
    }

    static void returnToLobby() {
        NetworkClient network = NetworkClient.getInstance();
        StartScreen lobby = new StartScreen(Integer.toString(network.getServerPort()));
        lobby.hostField.setText(network.getServerHost());
        lobby.nameField.setText(network.getMyNickname());
        lobby.bindNetworkListeners();
        lobby.setVisible(true);
        lobby.showRoomList();
    }

    private void bindNetworkListeners() {
        network.setMessageListener(this::receive);
        network.setDisconnectListener(() -> {
            if (isDisplayable() && (connected || connecting)) disconnected("서버 연결이 종료되었습니다.");
        });
    }

    private void showRoomList() {
        connected = true;
        statusLabel.setText("방을 더블클릭하거나 선택한 방 입장을 누르세요.");
        refreshTimer.start();
        network.send(Protocol.ROOM_LIST);
        updateControls();
    }

    private void connect(boolean quick) {
        if (connecting) return;
        String host = hostField.getText().strip();
        String nickname = nameField.getText().strip();
        int port;
        try {
            port = Integer.parseInt(portField.getText().strip());
            if (port < 1 || port > 65535) throw new NumberFormatException();
        } catch (NumberFormatException ex) {
            statusLabel.setText("포트 번호는 1~65535 사이여야 합니다.");
            return;
        }
        if (host.isEmpty() || !nickname.matches("[\\p{L}\\p{N}_-]{1,20}")) {
            statusLabel.setText("서버 주소와 이름을 확인하세요. 이름은 문자·숫자·_·- 1~20자입니다.");
            return;
        }

        connecting = true;
        quickAfterConnect = quick;
        network.setMyNickname(nickname);
        bindNetworkListeners();
        statusLabel.setText("서버 연결 중...");
        updateControls();
        new Thread(() -> {
            try {
                network.connect(host, port, nickname);
            } catch (IOException ex) {
                SwingUtilities.invokeLater(() -> disconnected("서버에 연결하지 못했습니다."));
            }
        }, "lobby-connect").start();
    }

    private void receive(String line) {
        if (line.startsWith(Protocol.JOIN_OK + " ")) {
            network.setMyPlayerId(Integer.parseInt(line.substring(Protocol.JOIN_OK.length() + 1)));
            connecting = false;
            showRoomList();
            if (quickAfterConnect) requestRoom(Protocol.ROOM_QUICK_JOIN);
        } else if (line.equals(Protocol.ROOM_LIST_RESULT) || line.startsWith(Protocol.ROOM_LIST_RESULT + " ")) {
            updateRoomList(line.substring(Protocol.ROOM_LIST_RESULT.length()).strip());
        } else if (line.startsWith(Protocol.ROOM_CREATED + " ") || line.startsWith(Protocol.ROOM_JOINED + " ")) {
            refreshTimer.stop();
            new RoomScreen();
            dispose();
        } else if (line.startsWith(Protocol.JOIN_FAIL + " ")) {
            disconnected(line.endsWith(" DUPLICATE_NAME") ? "이미 사용 중인 이름입니다." : "서버 참가에 실패했습니다.");
        } else if (line.startsWith(Protocol.ERROR + " ")) {
            joining = false;
            String message = switch (line.substring(Protocol.ERROR.length()).strip()) {
                case "UNKNOWN_COMMAND" -> "이 서버는 해당 명령을 지원하지 않습니다. 서버 버전과 포트를 확인하세요.";
                case "ROOM_FULL" -> "방이 가득 찼습니다. 다른 방을 선택하세요.";
                case "GAME_ALREADY_STARTED" -> "이미 시작한 방입니다. 다른 방을 선택하세요.";
                case "ROOM_NOT_FOUND" -> "방이 사라졌습니다. 다른 방을 선택하세요.";
                default -> "방에 입장하지 못했습니다. 목록을 다시 불러옵니다.";
            };
            statusLabel.setText(message);
            network.send(Protocol.ROOM_LIST);
        }
        updateControls();
    }

    private void updateRoomList(String data) {
        RoomEntry selected = rooms.getSelectedValue();
        List<RoomEntry> entries = new ArrayList<>();
        for (String token : data.split(" ")) {
            String[] fields = token.split(":", 4);
            if (fields.length == 4) {
                entries.add(new RoomEntry(Integer.parseInt(fields[0]), fields[1], fields[2], "WAITING".equals(fields[3])));
            }
        }
        if (java.util.Collections.list(roomModel.elements()).equals(entries)) return;
        roomModel.clear();
        for (RoomEntry entry : entries) {
            roomModel.addElement(entry);
            if (selected != null && selected.id() == entry.id()) rooms.setSelectedIndex(roomModel.size() - 1);
        }
    }

    private void joinSelectedRoom() {
        RoomEntry selected = rooms.getSelectedValue();
        if (selected != null && selected.canJoin()) requestRoom(Protocol.ROOM_JOIN + " " + selected.id());
    }

    private void requestRoom(String command) {
        if (!connected || joining) return;
        joining = true;
        statusLabel.setText("방 입장 중...");
        updateControls();
        network.send(command);
    }

    private void disconnected(String message) {
        refreshTimer.stop();
        connecting = false;
        connected = false;
        joining = false;
        roomModel.clear();
        statusLabel.setText(message);
        updateControls();
    }

    private void updateControls() {
        boolean editable = !connecting && !connected;
        hostField.setEnabled(editable);
        portField.setEnabled(editable);
        nameField.setEnabled(editable);
        listButton.setText(connected ? "새로고침" : "방 목록 보기");
        listButton.setEnabled(!connecting && !joining);
        quickButton.setEnabled(!connecting && !joining);
        RoomEntry selected = rooms.getSelectedValue();
        joinButton.setEnabled(connected && !joining && selected != null && selected.canJoin());
    }

    public static void main(String[] args) {
        String initialPort = args.length > 0 ? args[0] : "5000";
        SwingUtilities.invokeLater(() -> new StartScreen(initialPort).setVisible(true));
    }
}
