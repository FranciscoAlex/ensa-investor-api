-- V17: Create newsletters table (MySQL)
CREATE TABLE newsletters (
    id               BIGINT AUTO_INCREMENT PRIMARY KEY,
    title            VARCHAR(500)  NOT NULL,
    description      VARCHAR(1000),
    edition          VARCHAR(100),
    publication_date DATE,
    document_url     VARCHAR(1000),
    cover_image_url  VARCHAR(1000),
    year             SMALLINT,
    is_published     TINYINT(1) DEFAULT 1,
    created_at       DATETIME DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE INDEX idx_nl_year ON newsletters (year);
