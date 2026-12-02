package com.auction.app.common.observer;

import com.auction.app.common.dto.NetworkMessage;

// Các lớp phụ trách các hành vi cập nhật theo thời gian thực sẽ triển khai interface này

public interface Observer {

    void update(NetworkMessage message);

}
