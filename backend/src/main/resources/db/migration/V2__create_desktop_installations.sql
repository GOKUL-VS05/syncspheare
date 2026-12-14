CREATE TABLE desktop_installations (
    id BIGINT NOT NULL AUTO_INCREMENT,
    desktop_id VARCHAR(36) NOT NULL,
    device_name VARCHAR(120) NOT NULL,
    owner_email VARCHAR(255) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    last_seen DATETIME(6) NOT NULL,
    active_device_id VARCHAR(255),
    active_session_last_seen DATETIME(6),
    PRIMARY KEY (id),
    CONSTRAINT uk_desktop_installations_desktop_id UNIQUE (desktop_id),
    INDEX idx_desktop_installations_owner_email (owner_email)
) ENGINE=InnoDB;
