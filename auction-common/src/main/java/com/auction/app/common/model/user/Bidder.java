package com.auction.app.common.model.user;

import com.auction.app.common.model.Bid;
import java.io.IOException;
import java.io.ObjectOutputStream;
import java.io.Serial;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** Người dùng có thể tham gia trả giá. */
public class Bidder extends User {
    private static final long serialVersionUID = 1L;

    private final List<Bid> placedBids = new ArrayList<>();

    public Bidder(String id, String username, String password, String email) {
        super(id, username, password, email);
    }

    @Serial
    private void writeObject(ObjectOutputStream out) throws IOException {
        ObjectOutputStream.PutField fields = out.putFields();
        synchronized (this) {
            fields.put("placedBids", new ArrayList<>(placedBids));
        }
        out.writeFields();
    }

    @Override
    public String getRole() {
        return "BIDDER";
    }

    @Override
    public boolean canBid() {
        return true;
    }

    // Ghi lại phiên đấu giá mà người dùng tham gia
    public synchronized void recordBid(Bid bid) {
        Objects.requireNonNull(bid, "bid cannot be null");
        placedBids.add(bid);
    }

    // Lấy ra danh sách các phiên đấu giá mà người dùng đã tham gia
    public synchronized List<Bid> getPlacedBids() {
        return Collections.unmodifiableList(new ArrayList<>(placedBids));
    }
}
