-- V16: Create investor_documents table (Oracle)
CREATE TABLE investor_documents (
    id           NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    title        VARCHAR2(500)  NOT NULL,
    document_url VARCHAR2(1000) NOT NULL,
    year         NUMBER(4),
    category     VARCHAR2(100),
    created_at   TIMESTAMP DEFAULT SYSTIMESTAMP
);

CREATE INDEX idx_idoc_year ON investor_documents (year);
