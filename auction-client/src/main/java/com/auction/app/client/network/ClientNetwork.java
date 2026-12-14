package com.auction.app.client.network;

import com.auction.app.common.dto.NetworkMessage;
import com.auction.app.common.dto.NetworkMessageJsonCodec;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

/**
 * Cổng giao tiếp mạng phía Client sử dụng Java Socket với giao thức JSON UTF-8 theo dòng ('\n').
 * Quản lý việc gửi và nhận {@link NetworkMessage}.
 */
public class ClientNetwork {

    private Socket socket;
    private BufferedWriter output;
    private BufferedReader input;
    private Thread listenerThread;

    private volatile boolean running;

    private volatile MessageListener messageListener;
    private volatile Consumer<String> disconnectListener;

    public void setMessageListener(MessageListener messageListener) {
        this.messageListener = messageListener;
    }

    public void setDisconnectListener(Consumer<String> disconnectListener) {
        this.disconnectListener = disconnectListener;
    }

    /**
     * Kết nối tới Server và khởi chạy luồng nền đọc các dòng JSON phản hồi.
     */
    public synchronized void connect(String host, int port) throws IOException {
        if (isConnected()) {
            return;
        }

        // Dọn dẹp kết nối cũ nếu có.
        disconnect();

        Socket newSocket = new Socket();

        try {
            newSocket.connect(new InetSocketAddress(host, port));

            // Mở cặp luồng văn bản UTF-8 để trao đổi JSON theo từng dòng (thay thế Object Streams).
            BufferedWriter newOutput = new BufferedWriter(
                    new OutputStreamWriter(newSocket.getOutputStream(), StandardCharsets.UTF_8));
            BufferedReader newInput = new BufferedReader(
                    new InputStreamReader(newSocket.getInputStream(), StandardCharsets.UTF_8));

            // Chỉ gán vào đối tượng sau khi khởi tạo thành công.
            this.socket = newSocket;
            this.output = newOutput;
            this.input = newInput;
            this.running = true;

            // Khởi chạy luồng nền daemon đọc liên tục các dòng JSON từ Server.
            this.listenerThread = new Thread(this::listenLoop, "Client-Network-Listener");
            this.listenerThread.setDaemon(true);
            this.listenerThread.start();
        } catch (IOException e) {
            try {
                newSocket.close();
            } catch (IOException ignored) {
            }
            throw e;
        }
    }

    /**
     * Gửi {@link NetworkMessage} tới Server dưới dạng một dòng JSON UTF-8 kết thúc bằng '\n'.
     */
    public synchronized void sendMessage(NetworkMessage msg) throws IOException {
        if (msg == null) {
            throw new IllegalArgumentException("NetworkMessage cannot be null");
        }

        if (!isConnected() || output == null) {
            throw new IOException("Client is not connected to the server");
        }

        NetworkMessageJsonCodec.writeMessage(output, msg);
    }

    /**
     * Vòng lặp nhận từng dòng JSON chạy trên luồng nền.
     */
    private void listenLoop() {
        BufferedReader currentInput = input;
        if (currentInput == null) {
            return;
        }

        while (isCurrentInput(currentInput)) {
            try {
                // Đọc một dòng JSON và giải mã thành NetworkMessage; null nghĩa là Server đã đóng kết nối (EOF).
                NetworkMessage message = NetworkMessageJsonCodec.readMessage(currentInput);
                if (message == null) {
                    handleUnexpectedDisconnect(currentInput, "Mất kết nối tới máy chủ.");
                    break;
                }

                // Chuyển gói tin hợp lệ cho listener (ClientSession) xử lý.
                MessageListener listener = messageListener;
                if (listener != null) {
                    listener.onMessageReceived(message);
                }
            } catch (SocketException e) {
                handleUnexpectedDisconnect(currentInput, "Mất kết nối tới máy chủ.");
                break;
            } catch (IOException | IllegalArgumentException e) {
                // Bắt cả lỗi I/O lẫn lỗi JSON sai định dạng để ngắt gọn và báo về tầng UI.
                handleUnexpectedDisconnect(
                        currentInput,
                        "Lỗi đọc dữ liệu từ máy chủ: " + e.getMessage());
                break;
            }
        }
    }

    // Kiểm tra luồng đọc hiện tại vẫn thuộc kết nối đang hoạt động (tránh xung đột khi reconnect).
    private synchronized boolean isCurrentInput(BufferedReader currentInput) {
        return running && input == currentInput;
    }

    /**
     * Xử lý khi kết nối bị mất ngoài ý muốn.
     */
    private synchronized void handleUnexpectedDisconnect(
            BufferedReader failedInput,
            String reason) {
        if (!running || input != failedInput) {
            return;
        }
        disconnect();

        Consumer<String> listener = disconnectListener;
        if (listener != null) {
            listener.accept(reason);
        }
    }

    /**
     * Đóng Socket và giải phóng tài nguyên luồng văn bản.
     */
    public synchronized void disconnect() {
        running = false;

        Socket oldSocket = socket;
        BufferedReader oldInput = input;
        BufferedWriter oldOutput = output;

        // Xóa tham chiếu để tránh sử dụng nhầm kết nối cũ.
        socket = null;
        input = null;
        output = null;
        listenerThread = null;

        // Đóng Socket trước để giải phóng readLine() đang chờ.
        if (oldSocket != null && !oldSocket.isClosed()) {
            try {
                oldSocket.close();
            } catch (IOException ignored) {
            }
        }

        if (oldInput != null) {
            try {
                oldInput.close();
            } catch (IOException ignored) {
            }
        }

        if (oldOutput != null) {
            try {
                oldOutput.close();
            } catch (IOException ignored) {
            }
        }
    }

    /**
     * Kiểm tra trạng thái kết nối.
     */
    public boolean isConnected() {
        return running
                && socket != null
                && socket.isConnected()
                && !socket.isClosed();
    }
}
