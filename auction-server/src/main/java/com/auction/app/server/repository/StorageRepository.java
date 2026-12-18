package com.auction.app.server.repository;

import java.io.IOException;

/**
 * Giao diện định nghĩa các thao tác lưu trữ và khôi phục trạng thái hệ thống đấu giá.
 */
public interface StorageRepository {

    /**
     * Lưu toàn bộ bản chụp trạng thái hệ thống xuống nguồn lưu trữ bền vững.
     *
     * @param filePath Đường dẫn tệp cơ sở dữ liệu
     * @param data     Bản chụp dữ liệu cần lưu
     * @throws IOException Lỗi trong quá trình ghi dữ liệu
     */
    void save(String filePath, AuctionDataSnapshot data) throws IOException;

    /**
     * Tải bản chụp trạng thái hệ thống từ đường dẫn cơ sở dữ liệu chỉ định.
     *
     * @param filePath Đường dẫn tệp cơ sở dữ liệu
     * @return Bản chụp đã khôi phục, hoặc null nếu tệp chưa tồn tại
     * @throws IOException Lỗi trong quá trình đọc dữ liệu
     */
    AuctionDataSnapshot load(String filePath) throws IOException;
}
