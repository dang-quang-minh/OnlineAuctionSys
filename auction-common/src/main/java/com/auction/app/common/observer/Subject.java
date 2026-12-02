package com.auction.app.common.observer;

import com.auction.app.common.dto.NetworkMessage;

// Các lớp phụ trách các chủ thể có vai trò cập nhật thông tin theo thời gian thực sẽ triển khai interface này

public interface Subject {

    void registerObserver(Observer o);

    void removeObserver(Observer o);

    void notifyObservers(NetworkMessage message);

}