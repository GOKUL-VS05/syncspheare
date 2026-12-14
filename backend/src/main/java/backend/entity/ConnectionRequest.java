package backend.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "connection_requests")
public class ConnectionRequest {
    @Id public String requestId;
    public String deviceId;
    public String ownerEmail;
    public Instant expiresAt;
    public String requestedBy;
    public String desktopId;
    public String status;
    protected ConnectionRequest() { }
    public ConnectionRequest(String requestId, String deviceId, String ownerEmail, Instant expiresAt, String requestedBy, String desktopId) {
        this.requestId=requestId; this.deviceId=deviceId; this.ownerEmail=ownerEmail; this.expiresAt=expiresAt;
        this.requestedBy=requestedBy; this.desktopId=desktopId; this.status="PENDING";
    }
}
