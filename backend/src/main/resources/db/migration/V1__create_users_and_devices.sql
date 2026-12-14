CREATE TABLE users (
    id BIGINT NOT NULL AUTO_INCREMENT,
    full_name VARCHAR(255) NOT NULL,
    email VARCHAR(255) NOT NULL,
    password VARCHAR(255) NOT NULL,
    role VARCHAR(255) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_users_email UNIQUE (email)
) ENGINE=InnoDB;

CREATE TABLE devices (
    id BIGINT NOT NULL AUTO_INCREMENT,
    device_name VARCHAR(255),
    device_type VARCHAR(255),
    os VARCHAR(255),
    deviceuuid VARCHAR(255),
    online BOOLEAN NOT NULL,
    last_seen DATETIME(6),
    created_at DATETIME(6),
    owner_email VARCHAR(255),
    pairing_code VARCHAR(12),
    PRIMARY KEY (id),
    CONSTRAINT uk_devices_deviceuuid UNIQUE (deviceuuid)
) ENGINE=InnoDB;
