package client;

import common.Protocol;
import javax.swing.*;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;

public class RoomScreen extends JFrame {
    private static final String LOBBY_BGM_FILE = "insect_factory.wav";
    private static final float LOBBY_BGM_GAIN_DB = -20.0f;

    private JLabel statusLabel;
    private JButton readyBtn;
    private JButton startBtn;
    private JButton leaveBtn;
    private boolean leaving;
    private boolean canStart;
    private boolean isReady = false;
    private volatile boolean isTransitioning = false;

    private void ensureLobbyBgm() {
        if (!isTransitioning && !leaving) {
            SoundManager.playBgmLoop(LOBBY_BGM_FILE, LOBBY_BGM_GAIN_DB);
        }
    }

    public RoomScreen() {
        this(null);
    }

    RoomScreen(String roomState) {
        setTitle("Dice Clash - Room");
        setSize(480, 400);
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setLocationRelativeTo(null);
        setResizable(false);

        JPanel mainPanel = new JPanel(new BorderLayout(15, 15));
        mainPanel.setBorder(BorderFactory.createEmptyBorder(20, 20, 20, 20));
        mainPanel.setBackground(Color.WHITE);
        setContentPane(mainPanel);

        JLabel titleLabel = new JLabel("대전 대기실", JLabel.CENTER);
        titleLabel.setFont(new Font("SansSerif", Font.BOLD, 22));
        mainPanel.add(titleLabel, BorderLayout.NORTH);

        statusLabel = new JLabel("참가자 정보를 불러오는 중...", JLabel.CENTER);
        statusLabel.setFont(new Font("SansSerif", Font.PLAIN, 15));
        statusLabel.setForeground(new Color(60, 60, 60));
        mainPanel.add(statusLabel, BorderLayout.CENTER);

        JPanel bottomPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 10, 0));
        bottomPanel.setBackground(Color.WHITE);

        readyBtn = new JButton("준비 완료");
        readyBtn.setFont(new Font("SansSerif", Font.BOLD, 14));
        readyBtn.setPreferredSize(new Dimension(140, 45));
        readyBtn.setBackground(new Color(40, 140, 230));
        readyBtn.setForeground(Color.WHITE);
        readyBtn.setFocusPainted(false);
        readyBtn.setOpaque(true);
        readyBtn.setBorderPainted(false);
        readyBtn.setVisible(false);
        readyBtn.addActionListener(e -> toggleReadyState());

        startBtn = new JButton("게임 시작");
        startBtn.setFont(new Font("SansSerif", Font.BOLD, 14));
        startBtn.setPreferredSize(new Dimension(140, 45));
        startBtn.setBackground(new Color(40, 180, 80));
        startBtn.setForeground(Color.WHITE);
        startBtn.setFocusPainted(false);
        startBtn.setOpaque(true);
        startBtn.setBorderPainted(false);
        startBtn.setVisible(false);
        startBtn.setEnabled(false);
        startBtn.addActionListener(e -> NetworkClient.getInstance().send(Protocol.START_REQUEST));

        leaveBtn = new JButton("로비로 돌아가기");
        leaveBtn.setFont(new Font("SansSerif", Font.BOLD, 14));
        leaveBtn.setPreferredSize(new Dimension(144, 45));
        leaveBtn.addActionListener(e -> {
            leaving = true;
            updateActions();
            NetworkClient.getInstance().send(Protocol.ROOM_LEAVE);
        });
        bottomPanel.add(readyBtn);
        bottomPanel.add(startBtn);
        bottomPanel.add(leaveBtn);
        mainPanel.add(bottomPanel, BorderLayout.SOUTH);

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                isTransitioning = true;
            }
        });

        NetworkClient.getInstance().setMessageListener(this::handleServerMessage);
        if (roomState != null) parseAndDisplayRoomState(roomState);
        setVisible(true);
        SwingUtilities.invokeLater(this::ensureLobbyBgm);
    }

    private void toggleReadyState() {
        NetworkClient.getInstance().send(isReady ? Protocol.UNREADY : Protocol.READY);
    }

    private void handleServerMessage(String line) {
        if (isTransitioning) return;
        System.out.println("[RoomScreen 수신] " + line);

        if (line.startsWith(Protocol.ROOM_STATE + " ")) {
            parseAndDisplayRoomState(line.substring(Protocol.ROOM_STATE.length() + 1).strip());
        } else if (line.startsWith(Protocol.ROOM_LEFT + " ")) {
            isTransitioning = true;
            SoundManager.stopBgm();
            StartScreen.returnToLobby();
            dispose();
        } else if (line.startsWith(Protocol.START + " ")) {
            if (leaving) return;
            isTransitioning = true;
            SoundManager.stopBgm();
            new GameFrame();
            dispose();
        } else if (line.startsWith(Protocol.ERROR + " ")) {
            leaving = false;
            updateActions();
            JOptionPane.showMessageDialog(this, "알림: " + line.substring(Protocol.ERROR.length() + 1));
        }
    }

    private void parseAndDisplayRoomState(String data) {
        String[] tokens = data.split("\\s+");
        if (tokens.length < 3) return;
        String hostId = tokens[1];
        String myPlayerId = Integer.toString(NetworkClient.getInstance().getMyPlayerId());
        boolean amHost = hostId.equals(myPlayerId);
        boolean guestReady = false;
        int guestCount = 0;

        StringBuilder sb = new StringBuilder("<html><div style='text-align: center;'>");
        sb.append("<b>참가자 명단</b><br><br>");

        for (int index = 3; index < tokens.length; index++) {
            String[] member = tokens[index].split(":", 3);
            if (member.length < 2) continue;
            String playerId = member[0];
            boolean mine = playerId.equals(myPlayerId);
            boolean ready = "READY".equals(member[1]);
            String nickname = member.length == 3 ? member[2]
                    : mine ? NetworkClient.getInstance().getMyNickname() : "플레이어 " + playerId;
            boolean host = playerId.equals(hostId);
            if (mine) isReady = ready;
            if (!host) {
                guestCount++;
                guestReady = ready;
            }

            sb.append("• <b>").append(nickname);
            if (mine) sb.append(" (나)");
            sb.append("</b>");
            if (host) {
                sb.append(" <b><font color='#8A5200'>[방장]</font></b>");
            } else {
                sb.append(" : ").append(ready ? "<font color='green'><b>준비 완료</b></font>"
                        : "<font color='gray'>대기 중</font>");
            }
            sb.append("<br>");
        }
        sb.append("</div></html>");

        statusLabel.setText(sb.toString());
        boolean isWaiting = "WAITING".equals(tokens[2]);
        canStart = amHost && guestCount == 1 && guestReady && isWaiting;
        readyBtn.setVisible(!amHost);
        startBtn.setVisible(amHost);
        updateReadyButtonUI();
        updateActions();
        onRoomState(tokens[2]);
    }

    @Override
    public void addNotify() {
        super.addNotify();
        SwingUtilities.invokeLater(this::ensureLobbyBgm);
    }

    private void onRoomState(String status) {
        if ("WAITING".equals(status)) {
            ensureLobbyBgm();
        }
    }

    private void updateActions() {
        readyBtn.setEnabled(!leaving);
        startBtn.setEnabled(!leaving && canStart);
        leaveBtn.setEnabled(!leaving);
    }

    private void updateReadyButtonUI() {
        if (isReady) {
            readyBtn.setText("준비 취소");
            readyBtn.setBackground(new Color(220, 80, 80));
        } else {
            readyBtn.setText("준비 완료");
            readyBtn.setBackground(new Color(40, 140, 230));
        }
    }
}