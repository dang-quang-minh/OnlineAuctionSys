package com.auction.app.server.network;

import com.auction.app.common.dto.BidRequestDTO;
import com.auction.app.common.dto.LoginDTO;
import com.auction.app.common.dto.LoginResultDTO;
import com.auction.app.common.dto.NetworkMessage;
import com.auction.app.common.dto.NetworkMessageJsonCodec;
import com.auction.app.common.dto.RegisterRequestDTO;
import com.auction.app.common.dto.RegisterResultDTO;
import com.auction.app.server.service.AuctionManager;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServerNetworkTest {

    // Xác nhận server nhận yêu cầu LOGIN dạng JSON 1 dòng và phản hồi đúng JSON envelope LOGIN_RESULT.
    @Test
    void acceptsJsonLoginMessageAndReturnsJsonResult() throws Exception {
        try (ServerNetwork server = new ServerNetwork(0)) {
            server.start();

            try (Socket socket = new Socket("localhost", server.getPort())) {
                BufferedWriter output = new BufferedWriter(
                        new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
                BufferedReader input = new BufferedReader(
                        new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));

                NetworkMessageJsonCodec.writeMessage(output, new NetworkMessage(
                        NetworkMessage.LOGIN, new LoginDTO("admin", "admin123")));

                String rawJson = input.readLine();
                assertNotNull(rawJson);
                assertTrue(rawJson.startsWith("{\"type\":\"LOGIN_RESULT\""));

                NetworkMessage message = NetworkMessageJsonCodec.decode(rawJson);
                assertEquals(NetworkMessage.LOGIN_RESULT, message.getType());
                assertEquals(new LoginResultDTO(true, "Đăng nhập thành công.", "admin-001", "ADMIN"),
                        message.getPayload());
            }
        }
    }

    @Test
    void returnsErrorForNonExistentAuctionDetail() throws Exception {
        try (ServerNetwork server = new ServerNetwork(0)) {
            server.start();

            try (Socket socket = new Socket("localhost", server.getPort())) {
                BufferedWriter output = new BufferedWriter(
                        new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
                BufferedReader input = new BufferedReader(
                        new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));

                NetworkMessageJsonCodec.writeMessage(output, new NetworkMessage(
                        NetworkMessage.AUCTION_DETAIL, "non-existent-id"));

                NetworkMessage message = NetworkMessageJsonCodec.readMessage(input);
                assertNotNull(message);
                assertEquals(NetworkMessage.ERROR, message.getType());
            }
        }
    }

    @Test
    void defaultConstructorsShareAccountServiceWithClientHandlers() throws Exception {
        List<Supplier<ServerNetwork>> constructors = List.of(
                () -> new ServerNetwork(0),
                () -> new ServerNetwork(0, AuctionManager.getInstance()));

        int index = 0;
        for (Supplier<ServerNetwork> constructor : constructors) {
            try (ServerNetwork server = constructor.get()) {
                server.start();
                try (Socket socket = new Socket("localhost", server.getPort())) {
                    BufferedWriter output = new BufferedWriter(
                            new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
                    BufferedReader input = new BufferedReader(
                            new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));

                    String username = "shared_account_" + index++;
                    NetworkMessageJsonCodec.writeMessage(output, new NetworkMessage(
                            NetworkMessage.REGISTER,
                            new RegisterRequestDTO(
                                    username, username + "@test.com", "pass123", "BIDDER")));
                    NetworkMessage registerResponse = NetworkMessageJsonCodec.readMessage(input);
                    assertEquals(NetworkMessage.REGISTER_RESULT, registerResponse.getType());
                    assertTrue(((RegisterResultDTO) registerResponse.getPayload()).success());

                    NetworkMessageJsonCodec.writeMessage(output, new NetworkMessage(
                            NetworkMessage.LOGIN, new LoginDTO(username, "pass123")));
                    NetworkMessage loginResponse = NetworkMessageJsonCodec.readMessage(input);
                    LoginResultDTO login = (LoginResultDTO) loginResponse.getPayload();
                    assertEquals(NetworkMessage.LOGIN_RESULT, loginResponse.getType());
                    assertTrue(login.success());

                    NetworkMessageJsonCodec.writeMessage(output, new NetworkMessage(
                            NetworkMessage.PLACE_BID,
                            new BidRequestDTO("missing-auction", login.userId(), 150.0)));
                    NetworkMessage bidResponse = NetworkMessageJsonCodec.readMessage(input);
                    assertEquals(NetworkMessage.ERROR, bidResponse.getType());
                    assertTrue(!String.valueOf(bidResponse.getPayload())
                            .contains("cần đăng nhập"));
                }
            }
        }
    }
}
