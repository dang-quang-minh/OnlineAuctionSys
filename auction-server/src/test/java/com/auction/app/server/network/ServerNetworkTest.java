package com.auction.app.server.network;

import com.auction.app.common.dto.LoginDTO;
import com.auction.app.common.dto.LoginResultDTO;
import com.auction.app.common.dto.NetworkMessage;
import com.auction.app.common.dto.BidRequestDTO;
import com.auction.app.common.dto.RegisterRequestDTO;
import com.auction.app.common.dto.RegisterResultDTO;
import com.auction.app.server.service.AuctionManager;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.net.Socket;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServerNetworkTest {

    @Test
    void acceptsSerializedLoginMessageAndReturnsResult() throws Exception {
        try (ServerNetwork server = new ServerNetwork(0)) {
            server.start();

            try (Socket socket = new Socket("localhost", server.getPort())) {
                ObjectOutputStream output =
                        new ObjectOutputStream(socket.getOutputStream());
                output.flush();
                ObjectInputStream input =
                        new ObjectInputStream(socket.getInputStream());

                output.writeObject(new NetworkMessage(
                        NetworkMessage.LOGIN, new LoginDTO("admin", "admin123")));
                output.flush();

                Object response = input.readObject();
                assertTrue(response instanceof NetworkMessage);
                NetworkMessage message = (NetworkMessage) response;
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
                ObjectOutputStream output =
                        new ObjectOutputStream(socket.getOutputStream());
                output.flush();
                ObjectInputStream input =
                        new ObjectInputStream(socket.getInputStream());

                output.writeObject(new NetworkMessage(
                        NetworkMessage.AUCTION_DETAIL, "non-existent-id"));
                output.flush();

                Object response = input.readObject();
                assertTrue(response instanceof NetworkMessage);
                NetworkMessage message = (NetworkMessage) response;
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
            ObjectOutputStream output =
                    new ObjectOutputStream(socket.getOutputStream());
            output.flush();
            ObjectInputStream input =
                    new ObjectInputStream(socket.getInputStream());

            String username = "shared_account_" + index++;
            output.writeObject(new NetworkMessage(
                    NetworkMessage.REGISTER,
                    new RegisterRequestDTO(
                            username, username + "@test.com", "pass123", "BIDDER")));
            output.flush();
            NetworkMessage registerResponse = (NetworkMessage) input.readObject();
            assertEquals(NetworkMessage.REGISTER_RESULT, registerResponse.getType());
            assertTrue(((RegisterResultDTO) registerResponse.getPayload()).success());

            output.writeObject(new NetworkMessage(
                    NetworkMessage.LOGIN, new LoginDTO(username, "pass123")));
            output.flush();
            NetworkMessage loginResponse = (NetworkMessage) input.readObject();
            LoginResultDTO login = (LoginResultDTO) loginResponse.getPayload();
            assertEquals(NetworkMessage.LOGIN_RESULT, loginResponse.getType());
            assertTrue(login.success());

            output.writeObject(new NetworkMessage(
                    NetworkMessage.PLACE_BID,
                    new BidRequestDTO("missing-auction", login.userId(), 150.0)));
            output.flush();
            NetworkMessage bidResponse = (NetworkMessage) input.readObject();
            assertEquals(NetworkMessage.ERROR, bidResponse.getType());
            assertTrue(!String.valueOf(bidResponse.getPayload())
                    .contains("cần đăng nhập"));
        }
            }
        }
    }
}
