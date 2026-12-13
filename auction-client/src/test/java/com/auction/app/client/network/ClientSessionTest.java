package com.auction.app.client.network;

import com.auction.app.common.dto.AuctionDTO;
import com.auction.app.common.dto.AuctionDetailDTO;
import com.auction.app.common.dto.AuctionEndDTO;
import com.auction.app.common.dto.BidDTO;
import com.auction.app.common.dto.CreateAuctionRequestDTO;
import com.auction.app.common.dto.LoginDTO;
import com.auction.app.common.dto.LoginResultDTO;
import com.auction.app.common.dto.NetworkMessage;
import com.auction.app.common.dto.ProductDetailDTO;
import com.auction.app.common.dto.ProductResultDTO;
import com.auction.app.common.dto.RegisterRequestDTO;
import com.auction.app.common.dto.RegisterResultDTO;
import com.auction.app.common.model.AuctionStatus;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClientSessionTest {

    @Test
    void treatsAuctionRefreshBroadcastAsNotificationNotInvalidListResponse() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            Thread serverThread = new Thread(() -> {
                try (Socket socket = server.accept()) {
                    ObjectOutputStream output = new ObjectOutputStream(socket.getOutputStream());
                    output.flush();
                    ObjectInputStream input = new ObjectInputStream(socket.getInputStream());
                    NetworkMessage request = (NetworkMessage) input.readObject();
                    assertEquals(NetworkMessage.AUCTION_CANCEL, request.getType());
                    output.writeObject(new NetworkMessage(NetworkMessage.AUCTION_LIST, "REFRESH"));
                    output.flush();
                    output.writeObject(new NetworkMessage(NetworkMessage.AUCTION_CANCEL_RESULT,
                            new ProductResultDTO("auction-1", true, "cancelled")));
                    output.flush();
                } catch (Exception exception) {
                    throw new IllegalStateException(exception);
                }
            });
            serverThread.start();
            System.setProperty("auction.server.host", "localhost");
            System.setProperty("auction.server.port", Integer.toString(server.getLocalPort()));
            CountDownLatch responseReady = new CountDownLatch(1);
            AtomicReference<ProductResultDTO> response = new AtomicReference<>();
            AtomicReference<String> error = new AtomicReference<>();
            AtomicInteger refreshCount = new AtomicInteger();
            ClientSession session = ClientSession.getInstance();
            session.setAuctionRefreshConsumer(refreshCount::incrementAndGet);
            try {
                session.cancelAuction("auction-1", result -> {
                    response.set(result);
                    responseReady.countDown();
                }, error::set);
                assertTrue(responseReady.await(2, TimeUnit.SECONDS));
                assertEquals(new ProductResultDTO("auction-1", true, "cancelled"), response.get());
                assertEquals(1, refreshCount.get());
                assertNull(error.get());
            } finally {
                session.disconnect();
                System.clearProperty("auction.server.host");
                System.clearProperty("auction.server.port");
                serverThread.join(2000);
            }
        }
    }

    @Test
    void deliversCreateAuctionResponseToCaller() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            Thread serverThread = new Thread(() -> {
                try (Socket socket = server.accept()) {
                    ObjectOutputStream output = new ObjectOutputStream(socket.getOutputStream());
                    output.flush();
                    ObjectInputStream input = new ObjectInputStream(socket.getInputStream());
                    NetworkMessage request = (NetworkMessage) input.readObject();
                    assertEquals(NetworkMessage.CREATE_AUCTION, request.getType());
                    output.writeObject(new NetworkMessage(NetworkMessage.CREATE_AUCTION_RESULT,
                            new ProductResultDTO("auction-1", true, "created")));
                    output.flush();
                } catch (Exception exception) {
                    throw new IllegalStateException(exception);
                }
            });
            serverThread.start();
            System.setProperty("auction.server.host", "localhost");
            System.setProperty("auction.server.port", Integer.toString(server.getLocalPort()));
            CountDownLatch responseReady = new CountDownLatch(1);
            AtomicReference<ProductResultDTO> response = new AtomicReference<>();
            ClientSession session = ClientSession.getInstance();
            try {
                session.createAuction(new CreateAuctionRequestDTO("product-1", 10), result -> {
                    response.set(result);
                    responseReady.countDown();
                }, error -> responseReady.countDown());
                assertTrue(responseReady.await(2, TimeUnit.SECONDS));
                assertEquals(new ProductResultDTO("auction-1", true, "created"), response.get());
            } finally {
                session.disconnect();
                System.clearProperty("auction.server.host");
                System.clearProperty("auction.server.port");
                serverThread.join(2000);
            }
        }
    }

    @Test
    void sendsAuctionDetailThroughClientNetworkAndReceivesResponse() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            CountDownLatch serverReady = new CountDownLatch(1);
            Thread serverThread = new Thread(() -> serveAuctionDetail(server, serverReady));
            serverThread.start();
            assertTrue(serverReady.await(2, TimeUnit.SECONDS));

            System.setProperty("auction.server.host", "localhost");
            System.setProperty("auction.server.port",
                    Integer.toString(server.getLocalPort()));
            CountDownLatch responseReady = new CountDownLatch(1);
            AtomicReference<AuctionDetailDTO> response = new AtomicReference<>();
            ClientSession session = ClientSession.getInstance();
            try {
                session.requestAuctionDetail("auc-1", result -> {
                    response.set(result);
                    responseReady.countDown();
                }, error -> responseReady.countDown());
                assertTrue(responseReady.await(2, TimeUnit.SECONDS));
                AuctionDetailDTO detail = response.get();
                assertEquals("auc-1", detail.auction().auctionId());
                assertEquals("seller-1", detail.sellerUsername());
            } finally {
                session.disconnect();
                System.clearProperty("auction.server.host");
                System.clearProperty("auction.server.port");
                serverThread.join(2000);
            }
        }
    }

    @Test
    void sendsLoginThroughClientNetworkAndReceivesServerResponse() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            CountDownLatch serverReady = new CountDownLatch(1);
            Thread serverThread = new Thread(() -> serveLogin(server, serverReady));
            serverThread.start();
            assertTrue(serverReady.await(2, TimeUnit.SECONDS));

            System.setProperty("auction.server.host", "localhost");
            System.setProperty("auction.server.port",
                    Integer.toString(server.getLocalPort()));
            CountDownLatch responseReady = new CountDownLatch(1);
            AtomicReference<LoginResultDTO> response = new AtomicReference<>();
            ClientSession session = ClientSession.getInstance();
            try {
                session.login("admin", "admin123", result -> {
                    response.set(result);
                    responseReady.countDown();
                }, message -> responseReady.countDown());
                assertTrue(responseReady.await(2, TimeUnit.SECONDS));
                assertEquals(new LoginResultDTO(true, "ok"), response.get());
            } finally {
                session.disconnect();
                System.clearProperty("auction.server.host");
                System.clearProperty("auction.server.port");
            }
        }
    }

    @Test
    void failedLoginAfterSuccessfulLoginClearsSessionIdentity() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            CountDownLatch serverReady = new CountDownLatch(1);
            Thread serverThread = new Thread(() -> {
                serverReady.countDown();
                try (Socket socket = server.accept()) {
                    ObjectOutputStream output = new ObjectOutputStream(socket.getOutputStream());
                    output.flush();
                    ObjectInputStream input = new ObjectInputStream(socket.getInputStream());
                    input.readObject();
                    output.writeObject(new NetworkMessage(
                            NetworkMessage.LOGIN_RESULT,
                            new LoginResultDTO(true, "ok", "BID-1001", "BIDDER")));
                    output.flush();
                    input.readObject();
                    output.writeObject(new NetworkMessage(
                            NetworkMessage.LOGIN_RESULT,
                            new LoginResultDTO(false, "bad credentials", null, null)));
                    output.flush();
                } catch (Exception exception) {
                    throw new IllegalStateException(exception);
                }
            });
            serverThread.start();
            assertTrue(serverReady.await(2, TimeUnit.SECONDS));

            System.setProperty("auction.server.host", "localhost");
            System.setProperty("auction.server.port",
                    Integer.toString(server.getLocalPort()));
            CountDownLatch firstResponse = new CountDownLatch(1);
            CountDownLatch secondResponse = new CountDownLatch(1);
            ClientSession session = ClientSession.getInstance();
            try {
                session.login(
                        "first_user",
                        "pass123",
                        result -> firstResponse.countDown(),
                        message -> {
                        });
                assertTrue(firstResponse.await(2, TimeUnit.SECONDS));
                assertEquals("BID-1001", session.getCurrentUserId());
                assertEquals("BIDDER", session.getCurrentUserRole());
                assertEquals("first_user", session.getCurrentUsername());

                session.login(
                        "second_user",
                        "wrong",
                        result -> secondResponse.countDown(),
                        message -> {
                        });
                assertTrue(secondResponse.await(2, TimeUnit.SECONDS));
                assertNull(session.getCurrentUserId());
                assertNull(session.getCurrentUserRole());
                assertNull(session.getCurrentUsername());
            } finally {
                session.disconnect();
                System.clearProperty("auction.server.host");
                System.clearProperty("auction.server.port");
                serverThread.join(2000);
            }
        }
    }

    @Test
    void interleavedEventsDoNotConsumeResponseOrMisrouteErrors() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            CountDownLatch serverReady = new CountDownLatch(1);
            Thread serverThread = new Thread(() -> {
                serverReady.countDown();
                try (Socket socket = server.accept()) {
                    ObjectOutputStream output = new ObjectOutputStream(socket.getOutputStream());
                    output.flush();
                    ObjectInputStream input = new ObjectInputStream(socket.getInputStream());
                    input.readObject();
                    output.writeObject(new NetworkMessage(
                            NetworkMessage.AUCTION_ENDED,
                            new AuctionEndDTO("auc-event", null, 0, Instant.now())));
                    output.writeObject(new NetworkMessage(
                            NetworkMessage.NEW_BID,
                            new BidDTO("bid-1", "auc-event", "bidder-1", 150, Instant.now())));
                    output.writeObject(new NetworkMessage(
                            NetworkMessage.CREATE_AUCTION_RESULT,
                            new ProductResultDTO("auction-1", true, "created")));
                    output.flush();

                    input.readObject();
                    output.writeObject(new NetworkMessage(
                            NetworkMessage.ERROR, "detail failed"));
                    output.flush();
                } catch (Exception exception) {
                    throw new IllegalStateException(exception);
                }
            });
            serverThread.start();
            assertTrue(serverReady.await(2, TimeUnit.SECONDS));

            System.setProperty("auction.server.host", "localhost");
            System.setProperty("auction.server.port",
                    Integer.toString(server.getLocalPort()));
            CountDownLatch auctionEndReceived = new CountDownLatch(1);
            CountDownLatch bidReceived = new CountDownLatch(1);
            CountDownLatch createResponse = new CountDownLatch(1);
            CountDownLatch detailError = new CountDownLatch(1);
            AtomicReference<ProductResultDTO> created = new AtomicReference<>();
            AtomicReference<String> error = new AtomicReference<>();
            ClientSession session = ClientSession.getInstance();
            session.setAuctionEndConsumer(result -> auctionEndReceived.countDown());
            session.setBidConsumer(result -> bidReceived.countDown());
            try {
                session.createAuction(
                        new CreateAuctionRequestDTO("product-1", 10),
                        result -> {
                            created.set(result);
                            createResponse.countDown();
                        },
                        error::set);
                assertTrue(auctionEndReceived.await(2, TimeUnit.SECONDS));
                assertTrue(bidReceived.await(2, TimeUnit.SECONDS));
                assertTrue(createResponse.await(2, TimeUnit.SECONDS));
                assertEquals(new ProductResultDTO("auction-1", true, "created"), created.get());

                session.requestAuctionDetail(
                        "auc-event",
                        result -> {
                        },
                        message -> {
                            error.set(message);
                            detailError.countDown();
                        });
                assertTrue(detailError.await(2, TimeUnit.SECONDS));
                assertEquals("detail failed", error.get());
            } finally {
                session.disconnect();
                System.clearProperty("auction.server.host");
                System.clearProperty("auction.server.port");
                serverThread.join(2000);
            }
        }
    }

    @Test
    void disconnectFailsAndClearsAllPendingRequests() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            CountDownLatch requestsReceived = new CountDownLatch(1);
            Thread serverThread = new Thread(() -> {
                try (Socket socket = server.accept()) {
                    ObjectOutputStream output = new ObjectOutputStream(socket.getOutputStream());
                    output.flush();
                    ObjectInputStream input = new ObjectInputStream(socket.getInputStream());
                    input.readObject();
                    input.readObject();
                    requestsReceived.countDown();
                    input.readObject();
                } catch (Exception ignored) {
                    // Closing the client socket ends the pending read.
                }
            });
            serverThread.start();

            System.setProperty("auction.server.host", "localhost");
            System.setProperty("auction.server.port",
                    Integer.toString(server.getLocalPort()));
            CountDownLatch errorsReceived = new CountDownLatch(2);
            AtomicReference<String> lastError = new AtomicReference<>();
            ClientSession session = ClientSession.getInstance();
            try {
                session.createAuction(
                        new CreateAuctionRequestDTO("product-1", 10),
                        result -> {
                        },
                        message -> {
                            lastError.set(message);
                            errorsReceived.countDown();
                        });
                session.requestAuctionDetail(
                        "auc-1",
                        result -> {
                        },
                        message -> {
                            lastError.set(message);
                            errorsReceived.countDown();
                        });
                assertTrue(requestsReceived.await(2, TimeUnit.SECONDS));

                session.disconnect();

                assertTrue(errorsReceived.await(2, TimeUnit.SECONDS));
                assertTrue(lastError.get().contains("đóng"));
            } finally {
                session.disconnect();
                System.clearProperty("auction.server.host");
                System.clearProperty("auction.server.port");
                serverThread.join(2000);
            }
        }
    }

    @Test
    void sendsRegisterThroughClientNetworkAndReceivesServerResponse() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            CountDownLatch serverReady = new CountDownLatch(1);
            Thread serverThread = new Thread(() -> serveRegister(server, serverReady));
            serverThread.start();
            assertTrue(serverReady.await(2, TimeUnit.SECONDS));

            System.setProperty("auction.server.host", "localhost");
            System.setProperty("auction.server.port",
                    Integer.toString(server.getLocalPort()));
            CountDownLatch responseReady = new CountDownLatch(1);
            AtomicReference<RegisterResultDTO> response = new AtomicReference<>();
            ClientSession session = ClientSession.getInstance();
            try {
                session.register(new RegisterRequestDTO("new_user", "n@test.com", "pass", "BIDDER"), result -> {
                    response.set(result);
                    responseReady.countDown();
                }, message -> responseReady.countDown());
                assertTrue(responseReady.await(2, TimeUnit.SECONDS));
                assertEquals(new RegisterResultDTO(true, "registered"), response.get());
            } finally {
                session.disconnect();
                System.clearProperty("auction.server.host");
                System.clearProperty("auction.server.port");
            }
        }
    }

    private static void serveRegister(
            ServerSocket server,
            CountDownLatch serverReady) {
        serverReady.countDown();
        try (Socket socket = server.accept()) {
            ObjectOutputStream output =
                    new ObjectOutputStream(socket.getOutputStream());
            output.flush();
            ObjectInputStream input =
                    new ObjectInputStream(socket.getInputStream());
            NetworkMessage request = (NetworkMessage) input.readObject();
            assertEquals(NetworkMessage.REGISTER, request.getType());
            assertTrue(request.getPayload() instanceof RegisterRequestDTO);
            output.writeObject(new NetworkMessage(
                    NetworkMessage.REGISTER_RESULT, new RegisterResultDTO(true, "registered")));
            output.flush();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static void serveLogin(
            ServerSocket server,
            CountDownLatch serverReady) {
        serverReady.countDown();
        try (Socket socket = server.accept()) {
            ObjectOutputStream output =
                    new ObjectOutputStream(socket.getOutputStream());
            output.flush();
            ObjectInputStream input =
                    new ObjectInputStream(socket.getInputStream());
            NetworkMessage request = (NetworkMessage) input.readObject();
            assertEquals(NetworkMessage.LOGIN, request.getType());
            assertTrue(request.getPayload() instanceof LoginDTO);
            output.writeObject(new NetworkMessage(
                    NetworkMessage.LOGIN_RESULT, new LoginResultDTO(true, "ok")));
            output.flush();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static void serveAuctionDetail(
            ServerSocket server,
            CountDownLatch serverReady) {
        serverReady.countDown();
        try (Socket socket = server.accept()) {
            ObjectOutputStream output =
                    new ObjectOutputStream(socket.getOutputStream());
            output.flush();
            ObjectInputStream input =
                    new ObjectInputStream(socket.getInputStream());
            NetworkMessage request = (NetworkMessage) input.readObject();
            assertEquals(NetworkMessage.AUCTION_DETAIL, request.getType());
            AuctionDTO auction = new AuctionDTO("auc-1", "Product A", 1000.0,
                    AuctionStatus.RUNNING, Instant.now(), "B0001");
            ProductDetailDTO product = new ProductDetailDTO(
                    "p1", "s1", "ART", "Product A", 1000.0, "Artist", null, null);
            AuctionDetailDTO detail = new AuctionDetailDTO(auction, product, "seller-1");
            output.writeObject(new NetworkMessage(
                    NetworkMessage.AUCTION_DETAIL_RESULT, detail));
            output.flush();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}
