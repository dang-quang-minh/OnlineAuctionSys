package com.auction.app.client.network;

import com.auction.app.common.dto.AuctionDTO;
import com.auction.app.common.dto.AuctionDetailDTO;
import com.auction.app.common.dto.AuctionEndDTO;
import com.auction.app.common.dto.BidDTO;
import com.auction.app.common.dto.CreateAuctionRequestDTO;
import com.auction.app.common.dto.LoginDTO;
import com.auction.app.common.dto.LoginResultDTO;
import com.auction.app.common.dto.NetworkMessage;
import com.auction.app.common.dto.NetworkMessageJsonCodec;
import com.auction.app.common.dto.ProductDetailDTO;
import com.auction.app.common.dto.ProductResultDTO;
import com.auction.app.common.dto.RegisterRequestDTO;
import com.auction.app.common.dto.RegisterResultDTO;
import com.auction.app.common.dto.UserSummaryDTO;
import com.auction.app.common.model.AuctionStatus;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClientSessionTest {

    // Test 1: Xác minh gói tin Broadcast AUCTION_LIST("REFRESH") chỉ kích hoạt thông báo làm mới UI,
    // không bị hiểu nhầm là phản hồi lỗi cho AUCTION_LIST
    // và không làm ảnh hưởng đến gói tin AUCTION_CANCEL đang chờ phản hồi ngay sau đó.
    @Test
    void treatsAuctionRefreshBroadcastAsNotificationNotInvalidListResponse() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            Thread serverThread = new Thread(() -> {
                try (Socket socket = server.accept()) {
                    BufferedWriter output = writerOf(socket);
                    BufferedReader input = readerOf(socket);
                    NetworkMessage request = NetworkMessageJsonCodec.readMessage(input);
                    assertEquals(NetworkMessage.AUCTION_CANCEL, request.getType());
                    NetworkMessageJsonCodec.writeMessage(
                            output, new NetworkMessage(NetworkMessage.AUCTION_LIST, "REFRESH"));
                    NetworkMessageJsonCodec.writeMessage(output, new NetworkMessage(
                            NetworkMessage.AUCTION_CANCEL_RESULT,
                            new ProductResultDTO("auction-1", true, "cancelled")));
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

    // Test 2: Xác minh luồng tạo phiên đấu giá mới (CREATE_AUCTION -> CREATE_AUCTION_RESULT)
    // truyền đúng DTO qua JSON và trả kết quả về callback.
    @Test
    void deliversCreateAuctionResponseToCaller() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            Thread serverThread = new Thread(() -> {
                try (Socket socket = server.accept()) {
                    BufferedWriter output = writerOf(socket);
                    BufferedReader input = readerOf(socket);
                    NetworkMessage request = NetworkMessageJsonCodec.readMessage(input);
                    assertEquals(NetworkMessage.CREATE_AUCTION, request.getType());
                    NetworkMessageJsonCodec.writeMessage(output, new NetworkMessage(
                            NetworkMessage.CREATE_AUCTION_RESULT,
                            new ProductResultDTO("auction-1", true, "created")));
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

    // Test 3: Kiểm tra việc giải mã (deserialization) đối tượng lồng nhau phức tạp AuctionDetailDTO.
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

    // Test 4: Xác minh luồng gửi thông tin đăng nhập (LoginDTO)
    // và nhận phản hồi LoginResultDTO qua kết nối Socket thật.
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
                serverThread.join(2000);
            }
        }
    }

    // Test 5: Kiểm tra an toàn phiên (Session Hygiene): nếu người dùng đã đăng nhập thành công trước đó,
    // nhưng sau đó thực hiện một lần đăng nhập khác thất bại,
    // toàn bộ thông tin định danh cũ (userId, role, username) phải bị xóa sạch về null.
    @Test
    void failedLoginAfterSuccessfulLoginClearsSessionIdentity() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            CountDownLatch serverReady = new CountDownLatch(1);
            Thread serverThread = new Thread(() -> {
                serverReady.countDown();
                try (Socket socket = server.accept()) {
                    BufferedWriter output = writerOf(socket);
                    BufferedReader input = readerOf(socket);
                    NetworkMessageJsonCodec.readMessage(input);
                    NetworkMessageJsonCodec.writeMessage(output, new NetworkMessage(
                            NetworkMessage.LOGIN_RESULT,
                            new LoginResultDTO(true, "ok", "BID-1001", "BIDDER")));
                    NetworkMessageJsonCodec.readMessage(input);
                    NetworkMessageJsonCodec.writeMessage(output, new NetworkMessage(
                            NetworkMessage.LOGIN_RESULT,
                            new LoginResultDTO(false, "bad credentials", null, null)));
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

    // Test 6: Mô phỏng kịch bản tải nặng xen kẽ nhiều loại gói tin (Interleaved Events):
    // Hàng loạt sự kiện Broadcast chen ngang trước khi phản hồi CREATE_AUCTION_RESULT tới nơi,
    // và ngay sau đó một yêu cầu khác (AUCTION_DETAIL) nhận gói tin ERROR
    // -> đảm bảo không gói tin nào bị nuốt nhầm hay định tuyến sai callback.
    @Test
    void interleavedEventsDoNotConsumeResponseOrMisrouteErrors() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            CountDownLatch serverReady = new CountDownLatch(1);
            Thread serverThread = new Thread(() -> {
                serverReady.countDown();
                try (Socket socket = server.accept()) {
                    BufferedWriter output = writerOf(socket);
                    BufferedReader input = readerOf(socket);
                    NetworkMessageJsonCodec.readMessage(input);
                    NetworkMessageJsonCodec.writeMessage(output, new NetworkMessage(
                            NetworkMessage.AUCTION_ENDED,
                            new AuctionEndDTO("auc-event", null, 0, Instant.now())));
                    NetworkMessageJsonCodec.writeMessage(output, new NetworkMessage(
                            NetworkMessage.NEW_BID,
                            new BidDTO("bid-1", "auc-event", "bidder-1", 150, Instant.now())));
                    NetworkMessageJsonCodec.writeMessage(output, new NetworkMessage(
                            NetworkMessage.AUCTION_LIST, "REFRESH"));
                    NetworkMessageJsonCodec.writeMessage(output, new NetworkMessage(
                            NetworkMessage.CREATE_AUCTION_RESULT,
                            new ProductResultDTO("auction-1", true, "created")));

                    NetworkMessageJsonCodec.readMessage(input);
                    NetworkMessageJsonCodec.writeMessage(output, new NetworkMessage(
                            NetworkMessage.ERROR, "detail failed"));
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
            CountDownLatch refreshReceived = new CountDownLatch(1);
            CountDownLatch createResponse = new CountDownLatch(1);
            CountDownLatch detailError = new CountDownLatch(1);
            AtomicReference<ProductResultDTO> created = new AtomicReference<>();
            AtomicReference<String> error = new AtomicReference<>();
            ClientSession session = ClientSession.getInstance();
            session.setAuctionEndConsumer(result -> auctionEndReceived.countDown());
            session.setBidConsumer(result -> bidReceived.countDown());
            session.setAuctionRefreshConsumer(refreshReceived::countDown);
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
                assertTrue(refreshReceived.await(2, TimeUnit.SECONDS));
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

    // Kiểm tra broadcast AUCTION_LIST("REFRESH") gọi đúng callback làm mới mà không làm mất phiên đăng nhập,
    // đồng thời phiên vẫn tiếp tục gửi nhận USER_LIST / USER_LIST_RESULT bình thường qua JSON.
    @Test
    void auctionListRefreshBroadcastKeepsSessionAliveAndNotifiesListener() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            CountDownLatch serverReady = new CountDownLatch(1);
            Thread serverThread = new Thread(() -> {
                serverReady.countDown();
                try (Socket socket = server.accept()) {
                    BufferedWriter output = writerOf(socket);
                    BufferedReader input = readerOf(socket);
                    NetworkMessageJsonCodec.readMessage(input);
                    NetworkMessageJsonCodec.writeMessage(output, new NetworkMessage(
                            NetworkMessage.LOGIN_RESULT,
                            new LoginResultDTO(true, "ok", "BID-2001", "BIDDER")));
                    NetworkMessageJsonCodec.writeMessage(output, new NetworkMessage(
                            NetworkMessage.AUCTION_LIST, "REFRESH"));
                    NetworkMessage request = NetworkMessageJsonCodec.readMessage(input);
                    assertEquals(NetworkMessage.USER_LIST, request.getType());
                    ArrayList<UserSummaryDTO> users = new ArrayList<>(List.of(
                            new UserSummaryDTO("admin-001", "admin", "admin@auction.com", "ADMIN", true)));
                    NetworkMessageJsonCodec.writeMessage(output, new NetworkMessage(
                            NetworkMessage.USER_LIST_RESULT, users));
                } catch (Exception exception) {
                    throw new IllegalStateException(exception);
                }
            });
            serverThread.start();
            assertTrue(serverReady.await(2, TimeUnit.SECONDS));

            System.setProperty("auction.server.host", "localhost");
            System.setProperty("auction.server.port", Integer.toString(server.getLocalPort()));
            CountDownLatch loginDone = new CountDownLatch(1);
            CountDownLatch refreshDone = new CountDownLatch(1);
            CountDownLatch usersDone = new CountDownLatch(1);
            AtomicReference<List<UserSummaryDTO>> receivedUsers = new AtomicReference<>();
            ClientSession session = ClientSession.getInstance();
            session.setAuctionRefreshConsumer(refreshDone::countDown);
            try {
                session.login("bidder_x", "pass123", res -> loginDone.countDown(), err -> {
                });
                assertTrue(loginDone.await(2, TimeUnit.SECONDS));
                assertTrue(refreshDone.await(2, TimeUnit.SECONDS));
                assertEquals("BID-2001", session.getCurrentUserId());
                assertEquals("BIDDER", session.getCurrentUserRole());

                session.requestUsers(users -> {
                    receivedUsers.set(users);
                    usersDone.countDown();
                }, err -> usersDone.countDown());
                assertTrue(usersDone.await(2, TimeUnit.SECONDS));
                assertEquals(1, receivedUsers.get().size());
                assertEquals("admin", receivedUsers.get().get(0).username());
            } finally {
                session.disconnect();
                System.clearProperty("auction.server.host");
                System.clearProperty("auction.server.port");
                serverThread.join(2000);
            }
        }
    }

    // Test 8: Kiểm tra cơ chế dọn dẹp khi ngắt kết nối đột ngột (disconnect):
    // Toàn bộ các yêu cầu đang treo trong hàng đợi pendingRequests phải lập tức nhận thông báo lỗi qua errorConsumer
    // thay vì bị treo vĩnh viễn.
    @Test
    void disconnectFailsAndClearsAllPendingRequests() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            CountDownLatch requestsReceived = new CountDownLatch(1);
            Thread serverThread = new Thread(() -> {
                try (Socket socket = server.accept()) {
                    BufferedReader input = readerOf(socket);
                    NetworkMessageJsonCodec.readMessage(input);
                    NetworkMessageJsonCodec.readMessage(input);
                    requestsReceived.countDown();
                    NetworkMessageJsonCodec.readMessage(input);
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

    // Test 9: Xác minh luồng đăng ký tài khoản mới (REGISTER -> REGISTER_RESULT) qua giao thức JSON-over-Socket.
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
                serverThread.join(2000);
            }
        }
    }

    // Các hàm tiện ích (Helper Methods) tạo Server giả lập cho từng loại gói tin chuẩn.
    private static void serveRegister(
            ServerSocket server,
            CountDownLatch serverReady) {
        serverReady.countDown();
        try (Socket socket = server.accept()) {
            BufferedWriter output = writerOf(socket);
            BufferedReader input = readerOf(socket);
            NetworkMessage request = NetworkMessageJsonCodec.readMessage(input);
            assertEquals(NetworkMessage.REGISTER, request.getType());
            assertTrue(request.getPayload() instanceof RegisterRequestDTO);
            NetworkMessageJsonCodec.writeMessage(output, new NetworkMessage(
                    NetworkMessage.REGISTER_RESULT, new RegisterResultDTO(true, "registered")));
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static void serveLogin(
            ServerSocket server,
            CountDownLatch serverReady) {
        serverReady.countDown();
        try (Socket socket = server.accept()) {
            BufferedWriter output = writerOf(socket);
            BufferedReader input = readerOf(socket);
            NetworkMessage request = NetworkMessageJsonCodec.readMessage(input);
            assertEquals(NetworkMessage.LOGIN, request.getType());
            assertTrue(request.getPayload() instanceof LoginDTO);
            NetworkMessageJsonCodec.writeMessage(output, new NetworkMessage(
                    NetworkMessage.LOGIN_RESULT, new LoginResultDTO(true, "ok")));
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static void serveAuctionDetail(
            ServerSocket server,
            CountDownLatch serverReady) {
        serverReady.countDown();
        try (Socket socket = server.accept()) {
            BufferedWriter output = writerOf(socket);
            BufferedReader input = readerOf(socket);
            NetworkMessage request = NetworkMessageJsonCodec.readMessage(input);
            assertEquals(NetworkMessage.AUCTION_DETAIL, request.getType());
            AuctionDTO auction = new AuctionDTO("auc-1", "Product A", 1000.0,
                    AuctionStatus.RUNNING, Instant.now(), "B0001");
            ProductDetailDTO product = new ProductDetailDTO(
                    "p1", "s1", "ART", "Product A", 1000.0, "Artist", null, null);
            AuctionDetailDTO detail = new AuctionDetailDTO(auction, product, "seller-1");
            NetworkMessageJsonCodec.writeMessage(output, new NetworkMessage(
                    NetworkMessage.AUCTION_DETAIL_RESULT, detail));
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    // Tạo luồng ghi/đọc văn bản UTF-8 dùng chung cho server giả lập giao thức JSON theo dòng trong test.
    private static BufferedWriter writerOf(Socket socket) throws IOException {
        return new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
    }

    private static BufferedReader readerOf(Socket socket) throws IOException {
        return new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
    }
}
