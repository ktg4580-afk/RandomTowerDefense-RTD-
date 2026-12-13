package client;

import common.Protocol;
import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;
import javax.swing.SwingUtilities;

public class NetworkClient {
    private static NetworkClient instance;
    private volatile PrintWriter out;
    private Consumer<String> messageListener;
    private Runnable disconnectListener;
    private String serverHost;
    private int serverPort;
    private int myPlayerId;
    
 // NetworkClient.java 내부에 추가
    private String myNickname = "Player";

    public void setMyNickname(String nickname) {
        this.myNickname = nickname;
    }

    public String getMyNickname() {
        return myNickname;
    }

    public static NetworkClient getInstance() {
        if (instance == null) instance = new NetworkClient();
        return instance;
    }

    public void setMessageListener(Consumer<String> listener) {
        this.messageListener = listener;
    }

    public void setDisconnectListener(Runnable listener) {
        disconnectListener = listener;
    }

    String getServerHost() { return serverHost; }
    int getServerPort() { return serverPort; }

    public int getMyPlayerId() { return myPlayerId; }
    public void setMyPlayerId(int id) { this.myPlayerId = id; }

    public void connect(String host, int port, String nickname) throws IOException {
        Socket socket = new Socket(host, port);
        BufferedReader in;
        PrintWriter writer;
        try {
            in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            writer = new PrintWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), true);
        } catch (IOException ex) {
            socket.close();
            throw ex;
        }
        serverHost = host;
        serverPort = port;
        out = writer;

        // 서버 접속 직후 이름 등록 요청
        send(Protocol.JOIN + " " + nickname);

        new Thread(() -> {
            try (socket; in; writer) {
                String line;
                while ((line = in.readLine()) != null) {
                    final String msg = line;
                    SwingUtilities.invokeLater(() -> {
                        if (messageListener != null) messageListener.accept(msg);
                    });
                }
            } catch (IOException e) {
                System.out.println("서버 연결 종료: " + e.getMessage());
            } finally {
                SwingUtilities.invokeLater(() -> {
                    if (out != writer) return;
                    out = null;
                    if (disconnectListener != null) disconnectListener.run();
                });
            }
        }, "network-reader").start();
    }

    public void send(String msg) {
        PrintWriter writer = out;
        if (writer != null) writer.println(msg);
    }
}