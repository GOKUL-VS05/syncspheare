CREATE TABLE connection_requests (
    request_id VARCHAR(36) NOT NULL,
    device_id VARCHAR(64) NOT NULL,
    owner_email VARCHAR(255) NOT NULL,
    expires_at TIMESTAMP(6) NOT NULL,
    requested_by VARCHAR(16) NOT NULL,
    desktop_id VARCHAR(255) NOT NULL,
    status VARCHAR(16) NOT NULL,
    PRIMARY KEY (request_id)
) ENGINE=InnoDB;
CREATE INDEX ix_connection_requests_owner_desktop ON connection_requests(owner_email, desktop_id);
