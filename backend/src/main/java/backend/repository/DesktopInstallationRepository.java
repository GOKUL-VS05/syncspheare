package backend.repository;

import backend.entity.DesktopInstallation;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface DesktopInstallationRepository extends JpaRepository<DesktopInstallation, Long> {
    Optional<DesktopInstallation> findByDesktopId(String desktopId);

    Optional<DesktopInstallation> findByDesktopIdAndOwnerEmail(String desktopId, String ownerEmail);

    List<DesktopInstallation> findByOwnerEmailOrderByCreatedAtAsc(String ownerEmail);
}
