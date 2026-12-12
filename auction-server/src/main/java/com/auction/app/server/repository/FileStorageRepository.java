package com.auction.app.server.repository;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.OutputStream;
import java.io.Serializable;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Triển khai lưu và đọc dữ liệu tuần tự hóa xuống tệp nhị phân.
 * Sử dụng ReadWriteLock kết hợp ghi qua file tạm duy nhất rồi đổi tên nguyên tử
 * để tránh hỏng file snapshot khi có nhiều luồng đọc/ghi đồng thời hoặc tắt máy đột ngột.
 */
public class FileStorageRepository implements StorageRepository {

    // Khóa đọc-ghi cho phép nhiều luồng đọc song song nhưng chỉ một luồng được ghi tại một thời điểm
    private final ReentrantReadWriteLock rwLock = new ReentrantReadWriteLock();

    @Override
    public <T extends Serializable> void save(String filePath, T data) throws IOException {
        // Kiểm tra tham số đầu vào trước khi xin khóa để tránh lỗi cú pháp gây rò rỉ tài nguyên
        if (filePath == null || filePath.isBlank()) {
            throw new IllegalArgumentException("File path cannot be empty");
        }
        if (data == null) {
            throw new IllegalArgumentException("Data cannot be null");
        }

        // Chuẩn hóa đường dẫn đích về dạng tuyệt đối để luôn xác định được thư mục cha chứa file tạm
        Path target = Paths.get(filePath).toAbsolutePath().normalize();
        Path parent = target.getParent();
        Path temp = null;

        // Xin khóa ghi để đảm bảo chỉ một thao tác ghi snapshot xuống đĩa tại một thời điểm
        rwLock.writeLock().lock();
        try {
            if (Files.isDirectory(target)) {
                throw new IOException("Snapshot path is a directory: " + target);
            }
            // Tạo sẵn thư mục cha (ví dụ: data/) nếu chưa tồn tại trên đĩa
            if (parent != null) {
                Files.createDirectories(parent);
            }

            // Tạo file tạm có tên ngẫu nhiên duy nhất trong cùng thư mục đích
            // nhằm tránh đụng tên file .tmp nếu có nhiều nguồn cùng ghi và hỗ trợ atomic move
            String prefix = target.getFileName() + "-";
            temp = parent != null
                    ? Files.createTempFile(parent, prefix, ".tmp")
                    : Files.createTempFile(prefix, ".tmp");

            // Tách riêng OutputStream trong try-with-resources để luôn đóng file handle kể cả khi
            // constructor của ObjectOutputStream phát sinh lỗi
            try (OutputStream rawOut = Files.newOutputStream(temp);
                 BufferedOutputStream bufferedOut = new BufferedOutputStream(rawOut);
                 ObjectOutputStream oos = new ObjectOutputStream(bufferedOut)) {
                oos.writeObject(data);
                oos.flush();
            }

            // Hoán đổi file tạm sang file đích theo cơ chế nguyên tử (ATOMIC_MOVE),
            // nếu hệ thống tệp không hỗ trợ thì lùi về thay thế thông thường (REPLACE_EXISTING)
            try {
                Files.move(
                        temp,
                        target,
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE
                );
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(
                        temp,
                        target,
                        StandardCopyOption.REPLACE_EXISTING
                );
            }
        } finally {
            // Dọn file tạm nếu còn sót lại do lỗi ghi giữa chừng, sau đó luôn nhả khóa ghi
            try {
                if (temp != null) {
                    Files.deleteIfExists(temp);
                }
            } catch (IOException ignored) {
                // Bỏ qua nếu file tạm đã được move thành công hoặc hệ điều hành chưa giải phóng ngay
            } finally {
                rwLock.writeLock().unlock();
            }
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T extends Serializable> T load(String filePath)
            throws IOException, ClassNotFoundException {
        // Kiểm tra đường dẫn đầu vào hợp lệ trước khi thao tác I/O
        if (filePath == null || filePath.isBlank()) {
            throw new IllegalArgumentException("File path cannot be empty");
        }

        Path target = Paths.get(filePath).toAbsolutePath().normalize();

        // Xin khóa đọc để không đọc phải trạng thái dở dang khi luồng khác đang ghi file
        rwLock.readLock().lock();
        try {
            // Nếu file chưa tồn tại hoặc rỗng (0 byte) thì trả null để hệ thống tự khởi tạo sạch
            if (!Files.exists(target) || Files.size(target) == 0) {
                return null;
            }

            // Tách riêng InputStream trong try-with-resources để nếu file hỏng (ObjectInputStream ném
            // StreamCorruptedException ngay khi đọc header), OS file handle vẫn được đóng ngay lập tức
            try (InputStream rawIn = Files.newInputStream(target);
                 BufferedInputStream bufferedIn = new BufferedInputStream(rawIn);
                 ObjectInputStream ois = new ObjectInputStream(bufferedIn)) {
                return (T) ois.readObject();
            }
        } finally {
            // Luôn nhả khóa đọc dù đọc thành công hay phát sinh ngoại lệ (file hỏng / sai lớp)
            rwLock.readLock().unlock();
        }
    }
}
