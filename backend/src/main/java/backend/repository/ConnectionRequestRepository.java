package backend.repository;

import backend.entity.ConnectionRequest;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface ConnectionRequestRepository extends JpaRepository<ConnectionRequest, String> {
    List<ConnectionRequest> findByOwnerEmailAndDesktopId(String ownerEmail, String desktopId);
    List<ConnectionRequest> findByDeviceIdAndDesktopIdAndStatusOrderByExpiresAtDesc(
            String deviceId, String desktopId, String status);
}
