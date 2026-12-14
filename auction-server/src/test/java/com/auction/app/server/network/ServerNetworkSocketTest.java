package com.auction.app.server.network;

import com.auction.app.common.dto.NetworkMessage;
import com.auction.app.common.dto.NetworkMessageJsonCodec;
import com.auction.app.server.service.AuctionManager;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class ServerNetworkSocketTest {

    private static final int SOCKET_TIMEOUT_MILLIS =
            (int) TimeUnit.SECONDS.toMillis(3);

    @Test
    void routesRequestsToTheClientThatSentThem() throws Exception {
        try (ServerNetwork server = new ServerNetwork(0)) {
            server.registerHandler(
                    "PING",
                    request -> new NetworkMessage("PONG", request.getPayload()));
            server.start();

            try (TestClient first = connect(server);
                 TestClient second = connect(server)) {

                first.send(new NetworkMessage("PING", "from-first"));
                assertMessage(first.receive(), "PONG", "from-first");

                second.send(new NetworkMessage("PING", "from-second"));
                assertMessage(second.receive(), "PONG", "from-second");
            }
        }
    }

    @Test
    void serverContinuesServingRemainingClientAfterDisconnect() throws Exception {
        try (ServerNetwork server = new ServerNetwork(0)) {
            server.registerHandler(
                    "PING",
                    request -> new NetworkMessage("PONG", request.getPayload()));
            server.start();

            try (TestClient disconnected = connect(server);
                 TestClient remaining = connect(server)) {

                disconnected.close();

                remaining.send(new NetworkMessage("PING", "still-alive"));
                assertMessage(remaining.receive(), "PONG", "still-alive");
            }
        }
    }

    // Kiểm tra khi một client gửi dòng JSON sai cú pháp, server chỉ trả ERROR cho client đó
    // và không làm ảnh hưởng hay ngắt kết nối của các client khác.
    @Test
    void malformedJsonLineReturnsErrorWithoutAffectingOtherClients() throws Exception {
        try (ServerNetwork server = new ServerNetwork(0)) {
            server.registerHandler(
                    "PING",
                    request -> new NetworkMessage("PONG", request.getPayload()));
            server.start();

            try (TestClient badClient = connect(server);
                 TestClient healthyClient = connect(server)) {

                badClient.sendRawLine("{not-valid-json");
                NetworkMessage errorReply = badClient.receive();
                assertNotNull(errorReply);
                assertEquals(NetworkMessage.ERROR, errorReply.getType());

                healthyClient.send(new NetworkMessage("PING", "healthy"));
                assertMessage(healthyClient.receive(), "PONG", "healthy");
            }
        }
    }

    @Test
    void broadcastsEventsToEveryConnectedClient() throws Exception {
        try (ServerNetwork server = new ServerNetwork(0)) {
            server.registerHandler(
                    "PING",
                    request -> new NetworkMessage("PONG", request.getPayload()));
            server.start();

            try (TestClient first = connect(server);
                 TestClient second = connect(server)) {

                first.send(new NetworkMessage("PING", "ready-first"));
                assertMessage(first.receive(), "PONG", "ready-first");

                second.send(new NetworkMessage("PING", "ready-second"));
                assertMessage(second.receive(), "PONG", "ready-second");

                NetworkMessage event =
                        new NetworkMessage(NetworkMessage.NEW_BID, "test-event");

                AuctionManager.getInstance().notifyObservers(event);

                assertMessage(first.receive(), NetworkMessage.NEW_BID, "test-event");
                assertMessage(second.receive(), NetworkMessage.NEW_BID, "test-event");
            }
        }
    }

    private static void assertMessage(
            NetworkMessage actual,
            String expectedType,
            String expectedPayload) {

        assertNotNull(actual, "Không nhận được phản hồi từ server.");
        assertEquals(expectedType, actual.getType(), "Message type không đúng.");
        assertEquals(expectedPayload, actual.getPayload(), "Message payload không đúng.");
    }

    private static TestClient connect(ServerNetwork server) throws IOException {
        return new TestClient(server.getPort());
    }

    private static final class TestClient implements AutoCloseable {

        private final Socket socket;
        private final BufferedWriter output;
        private final BufferedReader input;

        private TestClient(int port) throws IOException {
            socket = new Socket("localhost", port);
            socket.setSoTimeout(SOCKET_TIMEOUT_MILLIS);
            output = new BufferedWriter(
                    new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
            input = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
        }

        private void send(NetworkMessage message) throws IOException {
            NetworkMessageJsonCodec.writeMessage(output, message);
        }

        private void sendRawLine(String rawLine) throws IOException {
            output.write(rawLine);
            output.write('\n');
            output.flush();
        }

        private NetworkMessage receive() throws IOException {
            NetworkMessage message = NetworkMessageJsonCodec.readMessage(input);
            if (message == null) {
                throw new IOException("Kết nối socket đã đóng trước khi nhận phản hồi.");
            }
            return message;
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }
}
