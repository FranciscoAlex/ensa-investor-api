-- V18: Seed newsletter records (Oracle)
INSERT INTO newsletters (title, description, edition, publication_date, document_url, cover_image_url, year, is_published)
VALUES (
  'Newsletter ENSA — 1.º Trimestre 2025',
  'Relatório trimestral com os principais indicadores financeiros e destaques operacionais do grupo ENSA referentes ao primeiro trimestre de 2025.',
  'Q1 2025',
  DATE '2025-04-15',
  'https://www.w3.org/WAI/WCAG21/Techniques/pdf/PDF1/sample.pdf',
  'https://images.unsplash.com/photo-1611974789855-9c2a0a7236a3?w=600&q=80',
  2025, 1
);
INSERT INTO newsletters (title, description, edition, publication_date, document_url, cover_image_url, year, is_published)
VALUES (
  'Newsletter ENSA — 2.º Trimestre 2025',
  'Análise detalhada dos resultados do segundo trimestre de 2025, incluindo desempenho por segmento de negócio e perspectivas para o semestre.',
  'Q2 2025',
  DATE '2025-07-18',
  'https://www.w3.org/WAI/WCAG21/Techniques/pdf/PDF2/sample.pdf',
  'https://images.unsplash.com/photo-1590283603385-17ffb3a7f29f?w=600&q=80',
  2025, 1
);
INSERT INTO newsletters (title, description, edition, publication_date, document_url, cover_image_url, year, is_published)
VALUES (
  'Relatório de Dados de Mercado — Junho 2025',
  'Tabelas e gráficos com dados históricos de cotação, volumes transaccionados e composição accionista. Formato Excel para análise directa.',
  'Jun 2025',
  DATE '2025-06-30',
  'https://file-examples.com/storage/fe44c7a6fe67a78d6f55059/2017/02/file_example_XLS_10.xls',
  'https://images.unsplash.com/photo-1551288049-bebda4e38f71?w=600&q=80',
  2025, 1
);
INSERT INTO newsletters (title, description, edition, publication_date, document_url, cover_image_url, year, is_published)
VALUES (
  'Boletim Informativo ENSA — Dezembro 2024',
  'Publicação de fecho de ano com resumo dos principais eventos corporativos, alterações à estrutura accionista e agenda de 2025.',
  'Dez 2024',
  DATE '2024-12-31',
  'https://www.w3.org/WAI/WCAG21/Techniques/pdf/PDF3/sample.pdf',
  'https://images.unsplash.com/photo-1507679799987-c73779587ccf?w=600&q=80',
  2024, 1
);
INSERT INTO newsletters (title, description, edition, publication_date, document_url, cover_image_url, year, is_published)
VALUES (
  'Análise Financeira Detalhada — 3.º Trimestre 2024',
  'Dashboard financeiro em Excel com séries temporais, rácios de rendibilidade, indicadores de liquidez e projecções para o quarto trimestre.',
  'Q3 2024',
  DATE '2024-10-22',
  'https://file-examples.com/storage/fe44c7a6fe67a78d6f55059/2017/02/file_example_XLSX_10.xlsx',
  'https://images.unsplash.com/photo-1543286386-713bdd548da4?w=600&q=80',
  2024, 1
);
INSERT INTO newsletters (title, description, edition, publication_date, document_url, cover_image_url, year, is_published)
VALUES (
  'Newsletter ENSA — Anual 2023',
  'Edição especial de balanço anual com entrevista à administração, mapa estratégico e principais conquistas do exercício de 2023.',
  'Anual 2023',
  DATE '2024-02-28',
  'https://www.w3.org/WAI/WCAG21/Techniques/pdf/PDF5/sample.pdf',
  'https://images.unsplash.com/photo-1486406146926-c627a92ad1ab?w=600&q=80',
  2023, 1
);
COMMIT;
