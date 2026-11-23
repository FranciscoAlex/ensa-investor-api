-- V16: Create investor_documents table (MySQL)
CREATE TABLE investor_documents (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    title        VARCHAR(500)  NOT NULL,
    document_url VARCHAR(1000) NOT NULL,
    year         SMALLINT,
    category     VARCHAR(100),
    created_at   DATETIME DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE INDEX idx_idoc_year ON investor_documents (year);
