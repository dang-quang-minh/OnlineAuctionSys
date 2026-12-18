package com.auction.app.server.service;

import com.auction.app.common.dto.BidDTO;
import com.auction.app.common.dto.AuctionEndDTO;
import com.auction.app.common.dto.AuctionCreateDTO;
import com.auction.app.common.dto.AuctionDTO;
import com.auction.app.common.dto.AuctionDetailDTO;
import com.auction.app.common.dto.CreateAuctionRequestDTO;
import com.auction.app.common.dto.BidRequestDTO;
import com.auction.app.common.dto.NetworkMessage;
import com.auction.app.common.exception.AuctionClosedException;
import com.auction.app.common.exception.InvalidBidException;
import com.auction.app.common.model.Auction;
import com.auction.app.common.model.AuctionStatus;
import com.auction.app.common.model.Bid;
import com.auction.app.common.model.product.Art;
import com.auction.app.common.model.user.Bidder;
import com.auction.app.common.model.user.Seller;
import com.auction.app.common.observer.Observer;
import com.auction.app.server.repository.AuctionDataSnapshot;
import com.auction.app.server.repository.SqlStorageRepository;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Chỉ test orchestration; quy tắc giá/trạng thái và khóa do Job 1 kiểm thử.
 */
class AuctionManagerTest {

    private static final Instant NOW = Instant.parse("2026-11-16T16:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private ScheduledExecutorService scheduler;
    private AuctionManager manager;

    @BeforeEach
    void setUp() {
        scheduler = mock(ScheduledExecutorService.class);
        manager = new AuctionManager(scheduler, CLOCK);
    }

    @AfterEach
    void tearDown() {
        manager.close();
    }

    @Test
    void createsAndLooksUpAuctionWithoutExposingInternalMap() {
        Auction auction = auction("A1", AuctionStatus.OPEN);

        assertSame(auction, manager.createAuction(auction));
        assertSame(auction, manager.getAuction("A1").orElseThrow());
        assertTrue(manager.getAuction("missing").isEmpty());
        manager.getAllAuctions().clear();
        assertTrue(manager.getAuction("A1").isPresent());
    }

    @Test
    void createRequestStartsAuctionAndRegistersIt() {
        AuctionHandler handler = new AuctionHandler(manager);
        Art product = new Art("P1", "S1", "Demo", 100, "Artist");
        Seller seller = new Seller("S1", "seller", "demo", "seller@example.com");

        AuctionDTO result = handler.createAuction(new AuctionCreateDTO("P1", 100, 60), seller, product);

        assertEquals(AuctionStatus.RUNNING, result.status());
        assertEquals(100, result.currentPrice());
        assertSame(product, handler.getAuction(result.auctionId()).getProduct());
        assertThrows(IllegalArgumentException.class,
                () -> handler.createAuction(new AuctionCreateDTO("P1", 50, 60), seller, product));
        assertThrows(IllegalArgumentException.class,
                () -> handler.createAuction(new AuctionCreateDTO("other", 100, 60), seller, product));
        assertThrows(IllegalArgumentException.class,
                () -> handler.createAuction(new AuctionCreateDTO("P1", 100, 0), seller, product));
    }

    @Test
    void sellerCreatesAuctionAndEachUserTracksItIndependently() throws Exception {
        AuctionHandler handler = new AuctionHandler(manager);
        Seller seller = new Seller("S1", "seller", "demo", "seller@example.com");
        Art product = new Art("P1", seller.getId(), "Demo", 100, "Artist");
        Seller otherSeller = new Seller("S2", "other", "demo", "other@example.com");
        CreateAuctionRequestDTO request = new CreateAuctionRequestDTO(product.getId(), 2);
        assertThrows(IllegalArgumentException.class, () -> handler.createAuction(request, otherSeller, product));
        assertThrows(IllegalArgumentException.class, () -> handler.setAuctionFollowed("U1", "missing", true));

        AuctionDTO created = handler.createAuction(request, seller, product);
        String auctionId = created.auctionId();
        assertThrows(IllegalArgumentException.class, () -> handler.setAuctionFollowed(" ", auctionId, true));

        handler.setAuctionFollowed("U1", auctionId, true);
        handler.setAuctionFollowed("U1", auctionId, true);
        assertEquals(List.of(created), handler.getFollowedAuctions("U1"));
        assertTrue(handler.getFollowedAuctions("U2").isEmpty());

        BidDTO firstBid = manager.processBid(auctionId, new BidRequestDTO(auctionId, "U1", 150));
        BidDTO secondBid = manager.processBid(auctionId, new BidRequestDTO(auctionId, "U2", 200));
        AuctionDetailDTO detail = handler.getAuctionDetail(auctionId);

        assertEquals(List.of(firstBid, secondBid), detail.bids());
        assertEquals(200, detail.auction().currentPrice());
        assertEquals("U2", detail.auction().winnerBidderId());
        assertEquals(created.endsAt(), detail.auction().endsAt());
        assertEquals(List.of(detail.auction()), handler.getFollowedAuctions("U1"));

        handler.setAuctionFollowed("U2", auctionId, true);
        handler.setAuctionFollowed("U1", auctionId, false);
        assertTrue(handler.getFollowedAuctions("U1").isEmpty());
        assertEquals(List.of(detail.auction()), handler.getFollowedAuctions("U2"));
    }

    @Test
    void duplicateIdDoesNotReplaceOriginalOrCreateAnotherTimer() {
        Auction original = auction("A1", AuctionStatus.RUNNING);
        manager.createAuction(original);

        assertThrows(IllegalArgumentException.class,
                () -> manager.createAuction(auction("A1", AuctionStatus.OPEN)));

        assertSame(original, manager.getAuction("A1").orElseThrow());
        verify(scheduler).schedule(any(Runnable.class), anyLong(), eq(TimeUnit.NANOSECONDS));
    }

    @Test
    void activeSnapshotIncludesOnlyOpenAndRunningAndCannotChangeRegistry() {
        for (AuctionStatus status : AuctionStatus.values()) {
            manager.createAuction(auction(status.name(), status));
        }
        Map<String, Auction> snapshot = manager.getActiveAuctions();

        assertEquals(2, snapshot.size());
        assertTrue(snapshot.containsKey("OPEN"));
        assertTrue(snapshot.containsKey("RUNNING"));
        assertThrows(UnsupportedOperationException.class, snapshot::clear);
        manager.createAuction(auction("new", AuctionStatus.OPEN));
        assertFalse(snapshot.containsKey("new"));
    }

    @Test
    void successfulBidCallsModelOnceAndPublishesExactReturnedBid() throws Exception {
        Auction auction = auction("A1", AuctionStatus.RUNNING);
        Bid bid = bid("server-bid-id", "U1", 150, NOW.minusSeconds(1));
        when(auction.placeBid(150, "U1", CLOCK)).thenReturn(bid);
        manager.createAuction(auction);
        Observer observer = mock(Observer.class);
        manager.registerObserver(observer);

        BidDTO result = manager.processBid("A1", new BidRequestDTO("A1", "U1", 150));

        assertEquals(new BidDTO("server-bid-id", "A1", "U1", 150, NOW.minusSeconds(1)), result);
        verify(auction).placeBid(150, "U1", CLOCK);
        ArgumentCaptor<NetworkMessage> event = ArgumentCaptor.forClass(NetworkMessage.class);
        verify(observer).update(event.capture());
        assertEquals(NetworkMessage.NEW_BID, event.getValue().getType());
        assertSame(result, event.getValue().getPayload());
    }

    @Test
    void invalidBidPropagatesSameExceptionAndDoesNotPublish() throws Exception {
        Auction auction = auction("A1", AuctionStatus.RUNNING);
        InvalidBidException failure = new InvalidBidException("Giá đặt quá thấp.");
        when(auction.placeBid(50, "U1", CLOCK)).thenThrow(failure);
        manager.createAuction(auction);
        Observer observer = mock(Observer.class);
        manager.registerObserver(observer);

        assertSame(failure, assertThrows(InvalidBidException.class,
                () -> manager.processBid("A1", new BidRequestDTO("A1", "U1", 50))));

        verify(auction).placeBid(50, "U1", CLOCK);
        verifyNoInteractions(observer);
    }

    @Test
    void closedAuctionPropagatesModelExceptionAndDoesNotPublish() throws Exception {
        Auction auction = auction("A1", AuctionStatus.FINISHED);
        AuctionClosedException failure = new AuctionClosedException("Phiên đã kết thúc.");
        when(auction.placeBid(150, "U1", CLOCK)).thenThrow(failure);
        manager.createAuction(auction);
        Observer observer = mock(Observer.class);
        manager.registerObserver(observer);

        assertSame(failure, assertThrows(AuctionClosedException.class,
                () -> manager.processBid("A1", new BidRequestDTO("A1", "U1", 150))));

        verifyNoInteractions(observer);
    }

    @Test
    void missingOrMismatchedAuctionIdNeverCallsModelOrPublishes() throws Exception {
        Auction auction = auction("A1", AuctionStatus.RUNNING);
        manager.createAuction(auction);
        Observer observer = mock(Observer.class);
        manager.registerObserver(observer);

        assertThrows(IllegalArgumentException.class,
                () -> manager.processBid("missing", new BidRequestDTO("missing", "U1", 150)));
        assertThrows(IllegalArgumentException.class,
                () -> manager.processBid("A1", new BidRequestDTO("other", "U1", 150)));

        verify(auction, never()).placeBid(anyDouble(), anyString(), eq(CLOCK));
        verifyNoInteractions(observer);
    }

    @Test
    void duplicateRegistrationAndRemovalDoNotProduceDuplicateUpdates() {
        Observer observer = mock(Observer.class);
        NetworkMessage message = new NetworkMessage(NetworkMessage.ERROR, "demo");
        manager.registerObserver(observer);
        manager.registerObserver(observer);

        manager.notifyObservers(message);
        manager.removeObserver(observer);
        manager.notifyObservers(message);

        verify(observer).update(message);
    }

    @Test
    void observerCanUnsubscribeAndRegisterAnotherObserverDuringNotification() {
        Observer nextObserver = mock(Observer.class);
        Observer currentObserver = new Observer() {
            @Override
            public void update(NetworkMessage message) {
                manager.removeObserver(this);
                manager.registerObserver(nextObserver);
            }
        };
        manager.registerObserver(currentObserver);
        NetworkMessage message = new NetworkMessage(NetworkMessage.ERROR, "demo");

        manager.notifyObservers(message);
        verifyNoInteractions(nextObserver);
        manager.notifyObservers(message);
        verify(nextObserver).update(message);
    }

    @Test
    void failingObserverDoesNotHideAcceptedBidOrBlockOtherObservers() throws Exception {
        Auction auction = auction("A1", AuctionStatus.RUNNING);
        Bid acceptedBid = bid("B1", "U1", 150, NOW);
        when(auction.placeBid(150, "U1", CLOCK)).thenReturn(acceptedBid);
        manager.createAuction(auction);
        Observer broken = mock(Observer.class);
        Observer healthy = mock(Observer.class);
        doThrow(new IllegalStateException("Observer demo bị lỗi.")).when(broken).update(any());
        manager.registerObserver(broken);
        manager.registerObserver(healthy);

        BidDTO result = manager.processBid("A1", new BidRequestDTO("A1", "U1", 150));

        assertEquals("B1", result.bidId());
        verify(broken).update(any(NetworkMessage.class));
        verify(healthy).update(any(NetworkMessage.class));
        verify(auction).placeBid(150, "U1", CLOCK);
    }

    @Test
    void schedulesFinishAtEndsAtWithoutRoundingDeadlineDown() {
        Auction auction = auction("A1", AuctionStatus.RUNNING);
        when(auction.getEndsAt()).thenReturn(NOW.plusSeconds(10).plusNanos(123));

        manager.createAuction(auction);

        verify(scheduler).schedule(any(Runnable.class), eq(10_000_000_123L), eq(TimeUnit.NANOSECONDS));
        verify(auction, never()).finishIfDue(any());
        deadlineTask().run();
        verify(auction).finishIfDue(NOW);
    }

    @Test
    void validLastSecondBidsExtendDeadlineAndOnlyFinalDeadlineClosesAuction() throws Exception {
        Instant originalDeadline = Instant.now().plusSeconds(120);
        // Điều khiển đồng hồ để kiểm tra đúng các mốc thời gian trong một lượt chạy test.
        AtomicReference<Instant> now = new AtomicReference<>(originalDeadline.minusSeconds(60));
        Clock currentClock = mock(Clock.class);
        when(currentClock.instant()).thenAnswer(call -> now.get());
        Art product = new Art("P1", "S1", "Demo", 100, "Artist");
        Seller seller = new Seller("S1", "seller", "demo", "seller@example.com");
        Auction auction = new Auction("A1", product, seller, originalDeadline);
        auction.start();

        try (AuctionManager timedManager = new AuctionManager(scheduler, currentClock)) {
            timedManager.createAuction(auction);
            AuctionHandler handler = new AuctionHandler(timedManager);
            List<NetworkMessage> events = new ArrayList<>();
            timedManager.registerObserver(events::add);
            timedManager.processBid("A1", new BidRequestDTO("A1", "U1", 150));
            assertEquals(originalDeadline, auction.getEndsAt());

            now.set(originalDeadline.minusSeconds(30));
            assertThrows(InvalidBidException.class,
                    () -> timedManager.processBid("A1", new BidRequestDTO("A1", "U2", 150)));
            assertEquals(originalDeadline, auction.getEndsAt());
            assertEquals(1, events.size());

            BidDTO firstExtension = timedManager.processBid("A1", new BidRequestDTO("A1", "U2", 200));
            Instant extendedDeadline = originalDeadline.plusSeconds(30);
            assertEquals(extendedDeadline, handler.getAuctionDetail("A1").auction().endsAt());
            assertEquals(firstExtension, events.get(1).getPayload());
            assertEquals("REFRESH", events.get(2).getPayload());

            // Kích hoạt tác vụ cũ đúng hạn ban đầu để kiểm tra việc đặt lịch lại.
            now.set(originalDeadline);
            deadlineTask().run();
            assertEquals(AuctionStatus.RUNNING, auction.getStatus());
            assertEquals(3, events.size());

            now.set(originalDeadline.plusSeconds(1));
            BidDTO secondExtension = timedManager.processBid("A1", new BidRequestDTO("A1", "U1", 250));
            Instant finalDeadline = originalDeadline.plusSeconds(60);
            assertEquals(finalDeadline, auction.getEndsAt());

            now.set(extendedDeadline);
            deadlineTasks(2).get(1).run();
            assertEquals(AuctionStatus.RUNNING, auction.getStatus());
            assertEquals(5, events.size());

            now.set(finalDeadline);
            assertThrows(AuctionClosedException.class,
                    () -> timedManager.processBid("A1", new BidRequestDTO("A1", "U2", 300)));
            Runnable finalCheck = deadlineTasks(3).get(2);
            finalCheck.run();
            finalCheck.run();
            assertEquals(AuctionStatus.FINISHED, auction.getStatus());
            assertEquals(finalDeadline, auction.getEndsAt());
            assertEquals(secondExtension, events.get(3).getPayload());
            assertEquals(new AuctionEndDTO("A1", "U1", 250, finalDeadline), events.get(5).getPayload());
            assertEquals(List.of(NetworkMessage.NEW_BID, NetworkMessage.NEW_BID, NetworkMessage.AUCTION_LIST,
                            NetworkMessage.NEW_BID, NetworkMessage.AUCTION_LIST, NetworkMessage.AUCTION_ENDED),
                    events.stream().map(NetworkMessage::getType).toList());
            verify(scheduler, times(2)).schedule(any(Runnable.class), eq(TimeUnit.SECONDS.toNanos(30)),
                    eq(TimeUnit.NANOSECONDS));
        }
    }

    @Test
    void pastDeadlineIsScheduledImmediately() {
        Auction auction = auction("A1", AuctionStatus.RUNNING);
        when(auction.getEndsAt()).thenReturn(NOW.minusSeconds(10));

        manager.createAuction(auction);

        verify(scheduler).schedule(any(Runnable.class), eq(0L), eq(TimeUnit.NANOSECONDS));
    }

    @Test
    void deadlinePublishesWinnerAndFinalPriceOnce() {
        Auction auction = auction("A1", AuctionStatus.RUNNING);
        when(auction.getStatus()).thenReturn(AuctionStatus.RUNNING, AuctionStatus.RUNNING, AuctionStatus.FINISHED);
        when(auction.getWinnerBidderId()).thenReturn("U1");
        when(auction.getCurrentPrice()).thenReturn(150.0);
        Observer observer = mock(Observer.class);
        manager.registerObserver(observer);
        manager.createAuction(auction);

        deadlineTask().run();

        ArgumentCaptor<NetworkMessage> message = ArgumentCaptor.forClass(NetworkMessage.class);
        verify(observer).update(message.capture());
        assertEquals(NetworkMessage.AUCTION_ENDED, message.getValue().getType());
        assertEquals(new AuctionEndDTO("A1", "U1", 150.0, NOW), message.getValue().getPayload());
    }

    @Test
    void deadlineCancelsAndPublishesRefreshWhenNoBidsExist() {
        Auction auction = auction("A1", AuctionStatus.RUNNING);
        when(auction.getStatus()).thenReturn(AuctionStatus.RUNNING, AuctionStatus.RUNNING, AuctionStatus.CANCELED);
        when(auction.getCurrentPrice()).thenReturn(100.0);
        Observer observer = mock(Observer.class);
        manager.registerObserver(observer);
        manager.createAuction(auction);

        deadlineTask().run();

        ArgumentCaptor<NetworkMessage> message = ArgumentCaptor.forClass(NetworkMessage.class);
        verify(observer).update(message.capture());
        assertEquals(NetworkMessage.AUCTION_LIST, message.getValue().getType());
        assertEquals("REFRESH", message.getValue().getPayload());
    }

    @Test
    void acceptedBidIsDeliveredBeforeAuctionEndedEvenWhenAnObserverIsSlow() throws Exception {
        Auction auction = auction("A1", AuctionStatus.RUNNING);
        when(auction.getStatus()).thenReturn(AuctionStatus.RUNNING, AuctionStatus.RUNNING, AuctionStatus.FINISHED);
        Bid accepted = bid("B1", "U1", 150, NOW);
        when(auction.placeBid(150, "U1", CLOCK)).thenReturn(accepted);
        when(auction.getWinnerBidderId()).thenReturn("U1");
        when(auction.getCurrentPrice()).thenReturn(150.0);
        CountDownLatch bidObserverEntered = new CountDownLatch(1);
        CountDownLatch releaseBidObserver = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(1);
        doAnswer(call -> {
            finished.countDown();
            return true;
        }).when(auction).finishIfDue(NOW);
        manager.createAuction(auction);
        Runnable deadline = deadlineTask();
        List<String> received = new CopyOnWriteArrayList<>();
        manager.registerObserver(message -> {
            if (NetworkMessage.NEW_BID.equals(message.getType())) {
                bidObserverEntered.countDown();
                try {
                    if (!releaseBidObserver.await(5, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Timed out waiting for the test.");
                    }
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                }
            }
        });
        manager.registerObserver(message -> received.add(message.getType()));
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<BidDTO> bid = workers.submit(
                    () -> manager.processBid("A1", new BidRequestDTO("A1", "U1", 150)));
            assertTrue(bidObserverEntered.await(5, TimeUnit.SECONDS));
            Future<?> finish = workers.submit(deadline);
            assertTrue(finished.await(5, TimeUnit.SECONDS));
            releaseBidObserver.countDown();
            bid.get(5, TimeUnit.SECONDS);
            finish.get(5, TimeUnit.SECONDS);
            assertEquals(List.of(NetworkMessage.NEW_BID, NetworkMessage.AUCTION_ENDED), received);
        } finally {
            releaseBidObserver.countDown();
            workers.shutdownNow();
        }
    }

    @Test
    void restoredRunningAuctionSchedulesDeadlineAndKeepsItsHistory(@TempDir Path tempDir) throws Exception {
        Instant originalDeadline = Instant.now().plusSeconds(120);
        Seller seller = new Seller("S1", "seller", "demo", "seller@example.com");
        Art product = new Art("P1", "S1", "Art", 100, "Artist");
        Auction original = new Auction("restored", product, seller, originalDeadline);
        original.start();
        original.setFollowedBy("U1", true);
        original.placeBid(150, "U1", Clock.fixed(originalDeadline.minusSeconds(5), ZoneOffset.UTC));
        Instant endsAt = original.getEndsAt();
        assertEquals(originalDeadline.plusSeconds(30), endsAt);

        String dbPath = tempDir.resolve("auction_restore.db").toString();
        SqlStorageRepository repository = new SqlStorageRepository();
        repository.save(dbPath, new AuctionDataSnapshot(
                Map.of(seller.getId(), seller),
                Map.of(product.getId(), product),
                Map.of(original.getAuctionId(), original)));
        Auction restored = repository.load(dbPath).getAuctions().get("restored");
        ScheduledExecutorService restoredScheduler = mock(ScheduledExecutorService.class);
        try (AuctionManager restoredManager = new AuctionManager(
                restoredScheduler, Clock.fixed(endsAt.minusSeconds(31), ZoneOffset.UTC))) {
            restoredManager.createAuction(restored);
            verify(restoredScheduler).schedule(any(Runnable.class), eq(TimeUnit.SECONDS.toNanos(31)),
                    eq(TimeUnit.NANOSECONDS));
            assertEquals(endsAt, restored.getEndsAt());
            assertEquals(List.of("restored"), new AuctionHandler(restoredManager).getFollowedAuctions("U1")
                    .stream().map(AuctionDTO::auctionId).toList());
            assertEquals(AuctionStatus.RUNNING, restored.getStatus());
            assertEquals(150, restored.getCurrentPrice());
            assertEquals("U1", restored.getWinningBid().orElseThrow().getBidderId());
            restoredManager.processBid("restored", new BidRequestDTO("restored", "U2", 200));
            assertEquals(2, restored.getBidHistory().size());
        }
        ScheduledExecutorService expiredScheduler = mock(ScheduledExecutorService.class);
        try (AuctionManager expiredManager = new AuctionManager(
                expiredScheduler, Clock.fixed(endsAt.plusSeconds(1), ZoneOffset.UTC))) {
            expiredManager.createAuction(restored);
            ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
            verify(expiredScheduler).schedule(task.capture(), eq(0L), eq(TimeUnit.NANOSECONDS));
            task.getValue().run();
            assertEquals(AuctionStatus.FINISHED, restored.getStatus());
            assertEquals("U2", restored.getWinningBid().orElseThrow().getBidderId());
        }
    }

    @Test
    void overdueOpenAuctionKeepsOnePendingCheckUntilItStarts() {
        Auction auction = auction("A1", AuctionStatus.OPEN);
        AtomicReference<AuctionStatus> state = new AtomicReference<>(AuctionStatus.OPEN);
        when(auction.getStatus()).thenAnswer(call -> state.get());
        doAnswer(call -> {
            state.set(AuctionStatus.FINISHED);
            return true;
        }).when(auction).finishIfDue(NOW);
        manager.createAuction(auction);

        // Đến hạn nhưng chưa start: không ép chuyển trạng thái, vẫn giữ một lịch kiểm tra tiếp.
        deadlineTask().run();
        verify(auction, never()).finishIfDue(any());
        List<Runnable> tasks = deadlineTasks(2);
        verify(scheduler).schedule(any(Runnable.class), eq(TimeUnit.MILLISECONDS.toNanos(100)),
                eq(TimeUnit.NANOSECONDS));

        tasks.get(1).run();
        verify(auction, never()).finishIfDue(any());
        tasks = deadlineTasks(3);

        // Mô phỏng model được start trễ; lần kiểm tra tiếp phải đóng phiên và dừng retry.
        state.set(AuctionStatus.RUNNING);
        tasks.get(2).run();
        verify(auction).finishIfDue(NOW);
        deadlineTasks(4);
        assertFalse(manager.getActiveAuctions().containsKey("A1"));
    }

    @Test
    void pendingOpenCheckStopsWhenAuctionReachesTerminalState() {
        Auction auction = auction("A1", AuctionStatus.OPEN);
        manager.createAuction(auction);
        deadlineTask().run();
        Runnable pendingCheck = deadlineTasks(2).get(1);
        when(auction.getStatus()).thenReturn(AuctionStatus.CANCELED);

        pendingCheck.run();

        verify(auction, never()).finishIfDue(any());
        deadlineTasks(2);
    }

    @Test
    void closeDuringOpenStateReadPreventsAnotherCheck() throws Exception {
        Auction auction = auction("A1", AuctionStatus.OPEN);
        CountDownLatch stateReadStarted = new CountDownLatch(1);
        CountDownLatch releaseStateRead = new CountDownLatch(1);
        AtomicInteger statusCalls = new AtomicInteger();
        when(auction.getStatus()).thenAnswer(call -> {
            if (statusCalls.incrementAndGet() >= 2) {
                stateReadStarted.countDown();
                assertTrue(releaseStateRead.await(5, TimeUnit.SECONDS));
            }
            return AuctionStatus.OPEN;
        });
        manager.createAuction(auction);
        Runnable task = deadlineTask();
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            Future<?> runningTask = worker.submit(task);
            assertTrue(stateReadStarted.await(5, TimeUnit.SECONDS));
            manager.close();
            releaseStateRead.countDown();
            runningTask.get(5, TimeUnit.SECONDS);

            deadlineTasks(1);
            verify(auction, never()).finishIfDue(any());
        } finally {
            releaseStateRead.countDown();
            worker.shutdownNow();
        }
    }

    @Test
    void creationWaitingForLockRecomputesDelayBeforeScheduling() throws Exception {
        ScheduledExecutorService blockedScheduler = mock(ScheduledExecutorService.class);
        Clock movingClock = mock(Clock.class);
        AtomicReference<Instant> currentTime = new AtomicReference<>(NOW);
        when(movingClock.instant()).thenAnswer(call -> currentTime.get());
        CountDownLatch firstScheduleEntered = new CountDownLatch(1);
        CountDownLatch releaseFirstSchedule = new CountDownLatch(1);
        AtomicInteger scheduleCalls = new AtomicInteger();
        List<Long> delays = new CopyOnWriteArrayList<>();
        when(blockedScheduler.schedule(any(Runnable.class), anyLong(), eq(TimeUnit.NANOSECONDS)))
                .thenAnswer(call -> {
                    if (scheduleCalls.incrementAndGet() == 1) {
                        firstScheduleEntered.countDown();
                        assertTrue(releaseFirstSchedule.await(5, TimeUnit.SECONDS));
                    }
                    delays.add(call.getArgument(1));
                    return null;
                });
        Auction firstAuction = auction("A1", AuctionStatus.RUNNING);
        Auction secondAuction = auction("A2", AuctionStatus.RUNNING);
        when(firstAuction.getEndsAt()).thenReturn(NOW.plusSeconds(10));
        when(secondAuction.getEndsAt()).thenReturn(NOW.plusSeconds(10));
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try (AuctionManager localManager = new AuctionManager(blockedScheduler, movingClock)) {
            FutureTask<Auction> secondCreation = new FutureTask<>(() -> localManager.createAuction(secondAuction));
            Thread secondThread = new Thread(secondCreation, "waiting-auction-creation");
            try {
                Future<Auction> firstCreation = worker.submit(() -> localManager.createAuction(firstAuction));
                assertTrue(firstScheduleEntered.await(5, TimeUnit.SECONDS));
                secondThread.start();
                long waitUntil = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (secondThread.getState() != Thread.State.BLOCKED && System.nanoTime() < waitUntil) {
                    LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1));
                }
                assertEquals(Thread.State.BLOCKED, secondThread.getState(), "Luồng tạo phiên phải đang chờ khóa.");
                currentTime.set(NOW.plusSeconds(20));
                releaseFirstSchedule.countDown();
                firstCreation.get(5, TimeUnit.SECONDS);
                secondCreation.get(5, TimeUnit.SECONDS);

                assertEquals(List.of(TimeUnit.SECONDS.toNanos(10), 0L), delays);
            } finally {
                releaseFirstSchedule.countDown();
                secondThread.interrupt();
                worker.shutdownNow();
            }
        }
    }

    @ParameterizedTest
    @EnumSource(value = AuctionStatus.class, names = {"PAID", "CANCELED"})
    void terminalAuctionsDoNotScheduleDeadlineCheck(AuctionStatus status) {
        Auction auction = auction("A1", status);
        manager.createAuction(auction);

        verifyNoInteractions(scheduler);
    }

    @Test
    void concurrentFinishDoesNotCreateAnotherTimerOrPublishTwice() {
        Auction auction = auction("A1", AuctionStatus.RUNNING);
        when(auction.getStatus()).thenReturn(AuctionStatus.RUNNING, AuctionStatus.FINISHED);
        when(auction.finishIfDue(NOW)).thenReturn(false);
        Observer observer = mock(Observer.class);
        manager.registerObserver(observer);
        manager.createAuction(auction);

        deadlineTask().run();

        deadlineTasks(1);
        verifyNoInteractions(observer);
    }

    @Test
    void schedulerFailureRollsBackNewAuction() {
        when(scheduler.schedule(any(Runnable.class), anyLong(), eq(TimeUnit.NANOSECONDS)))
                .thenThrow(new RejectedExecutionException("Scheduler đã dừng."));

        assertThrows(RejectedExecutionException.class,
                () -> manager.createAuction(auction("A1", AuctionStatus.RUNNING)));

        assertTrue(manager.getAuction("A1").isEmpty());
    }

    @Test
    void closeStopsTimersAndRejectsNewWrites() throws Exception {
        Auction auction = auction("A1", AuctionStatus.RUNNING);
        manager.createAuction(auction);
        Runnable task = deadlineTask();

        manager.close();
        manager.close();
        task.run();

        verify(scheduler).shutdownNow();
        verify(auction, never()).finishIfDue(any());
        assertThrows(IllegalStateException.class,
                () -> manager.createAuction(auction("A2", AuctionStatus.OPEN)));
        assertThrows(IllegalStateException.class,
                () -> manager.processBid("A1", new BidRequestDTO("A1", "U1", 150)));
        verify(auction, never()).placeBid(anyDouble(), anyString(), eq(CLOCK));
    }

    @Test
    void concurrentRequestsKeepTheirOwnBidAndNotifyStableObserverExactlyOnce() throws Exception {
        Auction auction = auction("A1", AuctionStatus.RUNNING);
        int requestCount = 16;
        for (int index = 0; index < requestCount; index++) {
            String bidderId = "U" + index;
            Bid acceptedBid = bid("B" + index, bidderId, 200 + index, NOW);
            when(auction.placeBid(200 + index, bidderId, CLOCK)).thenReturn(acceptedBid);
        }
        manager.createAuction(auction);
        ConcurrentLinkedQueue<NetworkMessage> messages = new ConcurrentLinkedQueue<>();
        manager.registerObserver(messages::add);
        ExecutorService workers = Executors.newFixedThreadPool(4);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<BidDTO>> results = new ArrayList<>();
        try {
            for (int index = 0; index < requestCount; index++) {
                int requestIndex = index;
                results.add(workers.submit(() -> {
                    start.await();
                    Observer temporaryObserver = mock(Observer.class);
                    manager.registerObserver(temporaryObserver);
                    try {
                        return manager.processBid("A1",
                                new BidRequestDTO("A1", "U" + requestIndex, 200 + requestIndex));
                    } finally {
                        manager.removeObserver(temporaryObserver);
                    }
                }));
            }
            start.countDown();
            for (int index = 0; index < requestCount; index++) {
                BidDTO result = results.get(index).get(5, TimeUnit.SECONDS);
                assertEquals("B" + index, result.bidId());
                assertEquals("U" + index, result.bidderId());
                assertEquals(200 + index, result.amount());
                assertEquals(1L, messages.stream().filter(message -> message.getPayload() == result).count());
            }
        } finally {
            start.countDown();
            workers.shutdownNow();
        }
        assertEquals(requestCount, messages.size());
        assertTrue(messages.stream().allMatch(message -> NetworkMessage.NEW_BID.equals(message.getType())));
        verify(auction, times(requestCount)).placeBid(anyDouble(), anyString(), eq(CLOCK));
    }

    @Test
    void realExecutorRunsDeadlineAndIsShutDownAfterUse() throws Exception {
        ScheduledExecutorService realScheduler = Executors.newSingleThreadScheduledExecutor();
        CountDownLatch finished = new CountDownLatch(1);
        Auction auction = auction("A1", AuctionStatus.RUNNING);
        when(auction.getEndsAt()).thenReturn(NOW.minusSeconds(1));
        doAnswer(invocation -> {
            finished.countDown();
            return true;
        }).when(auction).finishIfDue(NOW);

        try (AuctionManager localManager = new AuctionManager(realScheduler, CLOCK)) {
            localManager.createAuction(auction);
            assertTrue(finished.await(5, TimeUnit.SECONDS), "Scheduler phải kiểm tra hạn đóng phiên.");
            verify(auction).finishIfDue(NOW);
        }
        assertTrue(realScheduler.isShutdown());
    }

    @Test
    void realExecutorClosesModelStartedAfterDeadline() throws Exception {
        ScheduledExecutorService realScheduler = Executors.newSingleThreadScheduledExecutor();
        Instant endsAt = Instant.now().plusMillis(300);
        Auction auction = spy(new Auction("late-start",
                new Art("P1", "S01", "Demo", 100, "Artist"),
                new Seller("S1", "seller", "demo", "seller@example.com"), endsAt));
        CountDownLatch expiredOpenObserved = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(1);
        doAnswer(call -> {
            AuctionStatus status = (AuctionStatus) call.callRealMethod();
            if (status == AuctionStatus.OPEN && !Instant.now().isBefore(endsAt)) {
                expiredOpenObserved.countDown();
            }
            return status;
        }).when(auction).getStatus();
        doAnswer(call -> {
            call.callRealMethod();
            finished.countDown();
            return null;
        }).when(auction).finish();

        try (AuctionManager localManager = new AuctionManager(realScheduler, Clock.systemUTC())) {
            localManager.createAuction(auction);
            assertTrue(expiredOpenObserved.await(5, TimeUnit.SECONDS), "Phải quan sát OPEN sau hạn.");
            assertEquals(AuctionStatus.OPEN, auction.getStatus());
            auction.start();

            assertTrue(finished.await(5, TimeUnit.SECONDS), "Phiên start trễ vẫn phải được tự đóng.");
            assertEquals(AuctionStatus.CANCELED, auction.getStatus());
            verify(auction).finish();
            assertThrows(AuctionClosedException.class,
                    () -> localManager.processBid("late-start", new BidRequestDTO("late-start", "U1", 150)));
        }
        assertTrue(realScheduler.isShutdown());
    }

    // Kiểm tra quá hạn thanh toán 1 phút: tự động hủy phiên FINISHED sang CANCELED và mở khóa sản phẩm.
    @Test
    void cancelsFinishedAuctionIfUnpaidAfterOneMinute() throws Exception {
        Instant originalDeadline = Instant.now().plusSeconds(60);
        AtomicReference<Instant> currentTime = new AtomicReference<>(originalDeadline.minusSeconds(40));
        Clock movingClock = mock(Clock.class);
        when(movingClock.instant()).thenAnswer(call -> currentTime.get());

        Art product = new Art("P-PAY-1", "S1", "Bình gốm", 100, "Nghệ nhân");
        Seller seller = new Seller("S1", "seller", "demo", "seller@example.com");
        Auction auction = new Auction("A-PAY-1", product, seller, originalDeadline);
        auction.start();

        try (AuctionManager localManager = new AuctionManager(scheduler, movingClock)) {
            localManager.createAuction(auction);
            localManager.processBid("A-PAY-1", new BidRequestDTO("A-PAY-1", "U1", 150));

            // Đóng phiên khi hết hạn -> chuyển sang FINISHED và lên lịch 60 giây chờ thanh toán.
            currentTime.set(originalDeadline);
            deadlineTask().run();
            assertEquals(AuctionStatus.FINISHED, auction.getStatus());
            assertTrue(localManager.isProductUnavailableForAuction("P-PAY-1"));
            assertEquals("Đã bán", localManager.getProductListingStatus("P-PAY-1"));

            // Xác nhận tác vụ hẹn giờ 60 giây đã được đặt lịch và kích hoạt khi quá hạn.
            verify(scheduler).schedule(any(Runnable.class), eq(TimeUnit.MINUTES.toNanos(1)), eq(TimeUnit.NANOSECONDS));
            Runnable paymentTimeoutTask = deadlineTasks(2).get(1);
            paymentTimeoutTask.run();

            assertEquals(AuctionStatus.CANCELED, auction.getStatus());
            assertFalse(localManager.isProductUnavailableForAuction("P-PAY-1"));
            assertEquals("Chưa lên sàn", localManager.getProductListingStatus("P-PAY-1"));
        }
    }

    // Kiểm tra thanh toán thành công trong hạn 1 phút: chuyển sang PAID và không bị hủy khi timer chạy.
    @Test
    void keepsPaidAuctionWhenPaidWithinOneMinute() throws Exception {
        Instant originalDeadline = Instant.now().plusSeconds(60);
        AtomicReference<Instant> currentTime = new AtomicReference<>(originalDeadline.minusSeconds(40));
        Clock movingClock = mock(Clock.class);
        when(movingClock.instant()).thenAnswer(call -> currentTime.get());

        Art product = new Art("P-PAY-2", "S1", "Tranh sơn mài", 200, "Họa sĩ");
        Seller seller = new Seller("S1", "seller", "demo", "seller@example.com");
        Auction auction = new Auction("A-PAY-2", product, seller, originalDeadline);
        auction.start();

        try (AuctionManager localManager = new AuctionManager(scheduler, movingClock)) {
            localManager.createAuction(auction);
            localManager.processBid("A-PAY-2", new BidRequestDTO("A-PAY-2", "U1", 250));

            currentTime.set(originalDeadline);
            deadlineTask().run();
            assertEquals(AuctionStatus.FINISHED, auction.getStatus());

            // Người thắng thanh toán kịp thời hạn.
            assertTrue(localManager.processPayment("A-PAY-2", "U1").success());
            assertEquals(AuctionStatus.PAID, auction.getStatus());

            // Dù tác vụ timeout 1 phút chạy sau đó, phiên đã PAID vẫn không bị hủy.
            deadlineTasks(2).get(1).run();
            assertEquals(AuctionStatus.PAID, auction.getStatus());
            assertTrue(localManager.isProductUnavailableForAuction("P-PAY-2"));
            assertEquals("Đã bán", localManager.getProductListingStatus("P-PAY-2"));
        }
    }

    // Kiểm tra điều kiện sản phẩm được phép mang lên sàn: chỉ mở khóa khi chưa có phiên nào hoặc tất cả đều CANCELED.
    @Test
    void productAvailabilityDependsOnAuctionStatuses() {
        assertFalse(manager.isProductUnavailableForAuction("P-AVAIL"));
        assertEquals("Chưa lên sàn", manager.getProductListingStatus("P-AVAIL"));

        Auction canceledAuction = auction("A-CANCEL", AuctionStatus.CANCELED);
        when(canceledAuction.getProduct()).thenReturn(new Art("P-AVAIL", "S1", "Demo", 100, "Artist"));
        manager.createAuction(canceledAuction);

        assertFalse(manager.isProductUnavailableForAuction("P-AVAIL"));
        assertEquals("Chưa lên sàn", manager.getProductListingStatus("P-AVAIL"));

        Auction runningAuction = auction("A-RUN", AuctionStatus.RUNNING);
        when(runningAuction.getProduct()).thenReturn(new Art("P-AVAIL", "S1", "Demo", 100, "Artist"));
        manager.createAuction(runningAuction);

        assertTrue(manager.isProductUnavailableForAuction("P-AVAIL"));
        assertEquals("Đã lên sàn", manager.getProductListingStatus("P-AVAIL"));
    }

    @Test
    void registeredBidderUsernamePopulatesBidDetailAndEndDtos() throws Exception {
        assertNull(manager.resolveUsername(null));
        assertNull(manager.resolveUsername(" "));
        assertNull(manager.resolveUsername("UNKNOWN"));

        Instant deadline = Instant.now().plusSeconds(120);
        Seller seller = new Seller("S-NAME", "seller_name", "pass", "s@test.com");
        Bidder bidder = new Bidder("BID-9001", "cr7_bidder", "pass", "b@test.com");

        Auction auction = new Auction(
                "A-NAME", new Art("P-NAME", "S-NAME", "Tranh", 100, "Artist"), seller, deadline);
        auction.start();

        try (AuctionManager liveManager = new AuctionManager(
                mock(ScheduledExecutorService.class), Clock.fixed(deadline.minusSeconds(60), ZoneOffset.UTC))) {
            liveManager.registerUser(seller);
            liveManager.registerUser(bidder);
            liveManager.createAuction(auction);

            BidDTO bidDto = liveManager.processBid("A-NAME", new BidRequestDTO("A-NAME", "BID-9001", 150));
            assertEquals("cr7_bidder", bidDto.bidderUsername());
            assertEquals("cr7_bidder", bidDto.displayBidder());

            AuctionDetailDTO detail = new AuctionHandler(liveManager).getAuctionDetail("A-NAME");
            assertEquals("cr7_bidder", detail.auction().winnerUsername());
            assertEquals("cr7_bidder", detail.auction().displayWinner());
            assertEquals("cr7_bidder", detail.bids().get(0).bidderUsername());
        }

        ScheduledExecutorService endScheduler = mock(ScheduledExecutorService.class);
        try (AuctionManager endManager = new AuctionManager(
                endScheduler, Clock.fixed(deadline.plusSeconds(10), ZoneOffset.UTC))) {
            endManager.registerUser(bidder);
            Observer observer = mock(Observer.class);
            endManager.registerObserver(observer);
            endManager.createAuction(auction);
            ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
            verify(endScheduler).schedule(task.capture(), eq(0L), eq(TimeUnit.NANOSECONDS));
            task.getValue().run();

            ArgumentCaptor<NetworkMessage> msg = ArgumentCaptor.forClass(NetworkMessage.class);
            verify(observer).update(msg.capture());
            AuctionEndDTO endDto = (AuctionEndDTO) msg.getValue().getPayload();
            assertEquals("BID-9001", endDto.winnerBidderId());
            assertEquals("cr7_bidder", endDto.winnerUsername());
            assertEquals("cr7_bidder", endDto.displayWinner());
        }
    }

    private Auction auction(String auctionId, AuctionStatus status) {
        Auction auction = mock(Auction.class);
        when(auction.getAuctionId()).thenReturn(auctionId);
        when(auction.getStatus()).thenReturn(status);
        when(auction.getEndsAt()).thenReturn(NOW.plusSeconds(60));
        when(auction.finishIfDue(NOW)).thenReturn(true);
        return auction;
    }

    private Bid bid(String bidId, String bidderId, double amount, Instant bidTime) {
        Bid bid = mock(Bid.class);
        when(bid.getBidId()).thenReturn(bidId);
        when(bid.getBidderId()).thenReturn(bidderId);
        when(bid.getAmount()).thenReturn(amount);
        when(bid.getBidTime()).thenReturn(bidTime);
        return bid;
    }

    private Runnable deadlineTask() {
        return deadlineTasks(1).get(0);
    }

    private List<Runnable> deadlineTasks(int count) {
        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler, times(count)).schedule(task.capture(), anyLong(), eq(TimeUnit.NANOSECONDS));
        return task.getAllValues();
    }
}
