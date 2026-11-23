-- V17: Create newsletters table (Oracle)
CREATE TABLE newsletters (
    id               NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    title            VARCHAR2(500)  NOT NULL,
    description      VARCHAR2(1000),
    edition          VARCHAR2(100),
    publication_date DATE,
    document_url     VARCHAR2(1000),
    cover_image_url  VARCHAR2(1000),
    year             NUMBER(4),
    is_published     NUMBER(1) DEFAULT 1,
    created_at       TIMESTAMP DEFAULT SYSTIMESTAMP
);

CREATE INDEX idx_nl_year ON newsletters (year);
