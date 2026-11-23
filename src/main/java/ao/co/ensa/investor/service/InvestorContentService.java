package ao.co.ensa.investor.service;

import ao.co.ensa.investor.exception.BadRequestException;
import ao.co.ensa.investor.exception.ResourceNotFoundException;
import ao.co.ensa.investor.model.dto.*;
import ao.co.ensa.investor.model.entity.*;
import ao.co.ensa.investor.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.fasterxml.jackson.databind.ObjectMapper;
import ao.co.ensa.investor.model.entity.ContentBlock;
import ao.co.ensa.investor.repository.ContentBlockRepository;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Investor relations static content. All reads are cached in Redis (cache name:
 * "investorContent", TTL: 24h).
 */
@Service
@RequiredArgsConstructor
public class InvestorContentService {

    private final HistoricalMilestoneRepository historicalMilestoneRepository;
    private final BoardMemberRepository boardMemberRepository;
    private final CorporateGovernanceReportRepository corporateGovernanceReportRepository;
    private final FinancialStatementRepository financialStatementRepository;
    private final BusinessIndicatorRepository businessIndicatorRepository;
    private final CommunicationRepository communicationRepository;
    private final EventRepository eventRepository;
    private final SubsidiaryRepository subsidiaryRepository;
    private final GeneralAssemblyDocumentRepository generalAssemblyDocumentRepository;
    private final ContentBlockRepository contentBlockRepository;
    private final GeneralAssemblyRepository generalAssemblyRepository;
    private final ShareholderStructureRepository shareholderStructureRepository;
    private final InvestorRelationsRepository investorRelationsRepository;
    private final ExternalAuditorRepository externalAuditorRepository;
    private final InvestorDocumentRepository investorDocumentRepository;
    private final NewsletterRepository newsletterRepository;

    @Value("${app.upload.dir:./uploads}")
    private String uploadDir;

    @Value("${app.base-url:http://localhost:8080}")
    private String baseUrl;

    private static final List<String> IMAGE_EXTENSIONS = List.of(".jpg", ".jpeg", ".png", ".webp", ".gif", ".bmp",
            ".svg");
    private static final List<String> DOCUMENT_EXTENSIONS = List.of(".pdf", ".doc", ".docx", ".xlsx", ".xls");
    private static final long MAX_IMAGE_SIZE_BYTES = 120L * 1024 * 1024; // 120 MB
    private static final long MAX_DOCUMENT_SIZE_BYTES = 120L * 1024 * 1024; // 120 MB

    private static String safeExtension(String filename) {
        int idx = filename.lastIndexOf('.');
        return idx >= 0 ? filename.substring(idx).toLowerCase(Locale.ROOT) : "";
    }

    private static String getBasename(String filename) {
        int idx = filename.lastIndexOf('.');
        return idx >= 0 ? filename.substring(0, idx) : filename;
    }

    private static String normalizeFilename(String original) {
        return original.replaceAll("[^a-zA-Z0-9._-]", "_")
                .replaceAll("_{2,}", "_");
    }

    private <T> T readJson(String filename, Class<T> type) {
        ObjectMapper mapper = new ObjectMapper();
        mapper.configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

        // 1. Try DB first
        java.util.Optional<ContentBlock> blockOpt = contentBlockRepository.findByBlockKey(filename);
        if (blockOpt.isPresent()) {
            String data = blockOpt.get().getData();
            if (data != null && !data.isBlank()) {
                try {
                    return mapper.readValue(data, type);
                } catch (Exception e) {
                    // DB content is corrupt/stale — fall through to classpath
                    System.err.println("[WARN] Failed to parse DB content for " + filename + ": " + e.getMessage()
                            + " — falling back to classpath");
                }
            }
        }

        // 2. Load from classpath and persist (auto-seed or repair)
        try {
            ClassPathResource resource = new ClassPathResource(filename);
            try (InputStream is = resource.getInputStream()) {
                String json = new String(is.readAllBytes());
                T dto = mapper.readValue(json, type);
                ContentBlock block = blockOpt.orElseGet(ContentBlock::new);
                block.setBlockKey(filename);
                block.setData(json);
                block.setUpdatedAt(java.time.LocalDateTime.now());
                contentBlockRepository.save(block);
                return dto;
            }
        } catch (Exception e) {
            // Classpath file missing — return null, caller handles fallback
            System.err.println("[WARN] Failed to load classpath resource " + filename + ": " + e.getMessage());
            return null;
        }
    }

    private void writeJson(String filename, Object dto) {
        try {
            ObjectMapper mapper = new ObjectMapper();
            mapper.enable(com.fasterxml.jackson.databind.SerializationFeature.INDENT_OUTPUT);
            String json = mapper.writeValueAsString(dto);
            ContentBlock block = contentBlockRepository.findByBlockKey(filename)
                    .orElseGet(ContentBlock::new);
            block.setBlockKey(filename);
            block.setData(json);
            block.setUpdatedAt(java.time.LocalDateTime.now());
            contentBlockRepository.save(block);
        } catch (Exception e) {
            throw new RuntimeException("Failed to save " + filename, e);
        }
    }

    public List<Map<String, String>> listImageAssets() {
        try {
            Path root = Paths.get(uploadDir).toAbsolutePath().normalize();
            if (!Files.exists(root)) {
                return List.of();
            }

            List<Map<String, String>> assets = new ArrayList<>();
            try (var stream = Files.walk(root)) {
                stream.filter(Files::isRegularFile)
                        .forEach(path -> {
                            String filename = path.getFileName().toString();
                            String lower = filename.toLowerCase(Locale.ROOT);
                            boolean isImage = IMAGE_EXTENSIONS.stream().anyMatch(lower::endsWith);
                            if (!isImage) {
                                return;
                            }

                            Path relative = root.relativize(path);
                            String relativeUrl = relative.toString().replace('\\', '/');
                            String url = baseUrl + "/uploads/" + relativeUrl;
                            String extension = safeExtension(filename);
                            long sizeBytes;
                            String insertedAt;

                            try {
                                sizeBytes = Files.size(path);
                                insertedAt = Files.getLastModifiedTime(path).toInstant().toString();
                            } catch (Exception ex) {
                                sizeBytes = 0;
                                insertedAt = "";
                            }

                            assets.add(Map.of(
                                    "name", filename,
                                    "url", url,
                                    "path", relativeUrl,
                                    "extension", extension,
                                    "sizeBytes", Long.toString(sizeBytes),
                                    "insertedAt", insertedAt));
                        });
            }

            assets.sort(
                    Comparator.comparing((Map<String, String> item) -> item.getOrDefault("insertedAt", "")).reversed());
            return assets;
        } catch (IOException e) {
            throw new RuntimeException("Failed to list image assets", e);
        }
    }

    public String uploadSharedImage(MultipartFile file) {
        try {
            if (file.isEmpty()) {
                throw new RuntimeException("Image file is empty");
            }
            String original = file.getOriginalFilename() != null ? file.getOriginalFilename() : "image";
            String extension = safeExtension(original);
            if (!IMAGE_EXTENSIONS.contains(extension)) {
                throw new RuntimeException("Invalid image format. Allowed: jpg, jpeg, png, webp, gif, bmp, svg");
            }
            if (file.getSize() > MAX_IMAGE_SIZE_BYTES) {
                throw new RuntimeException("Image is too large. Max size is 120MB");
            }

            String filename = normalizeFilename(original);

            Path uploadPath = Paths.get(uploadDir, "shared-images");
            Files.createDirectories(uploadPath);
            Files.copy(file.getInputStream(), uploadPath.resolve(filename), StandardCopyOption.REPLACE_EXISTING);
            return baseUrl + "/uploads/shared-images/" + filename;
        } catch (IOException e) {
            throw new RuntimeException("Failed to upload shared image", e);
        }
    }

    private static final int MAX_RESIZE_WIDTH = 2400;

    /**
     * Returns a downscaled version of an uploaded image so small UI surfaces
     * (member cards, thumbnails) don't have to download the full-resolution
     * original. Results are cached on disk under uploads/_cache/w{width}/.
     * Degrades gracefully: if anything goes wrong (unsupported format, decode
     * failure, source smaller than the target) the original bytes are returned.
     */
    public byte[] getResizedImage(String relativePath, int requestedWidth) {
        Path source = null;
        try {
            if (relativePath == null || relativePath.contains("..")) {
                throw new IllegalArgumentException("Invalid path");
            }
            String clean = relativePath.replaceFirst("^/+", "");
            int width = Math.max(16, Math.min(MAX_RESIZE_WIDTH, requestedWidth));

            Path root = Paths.get(uploadDir).toAbsolutePath().normalize();
            source = root.resolve(clean).normalize();
            if (!source.startsWith(root) || !Files.exists(source)) {
                throw new java.io.FileNotFoundException(clean);
            }

            String ext = safeExtension(clean).replace(".", "").toLowerCase(Locale.ROOT);
            boolean resizable = ext.equals("jpg") || ext.equals("jpeg") || ext.equals("png");
            if (!resizable) {
                return Files.readAllBytes(source);
            }

            Path cache = root.resolve("_cache").resolve("w" + width).resolve(clean).normalize();
            if (Files.exists(cache)
                    && Files.getLastModifiedTime(cache).toMillis() >= Files.getLastModifiedTime(source).toMillis()) {
                return Files.readAllBytes(cache);
            }

            java.awt.image.BufferedImage src = javax.imageio.ImageIO.read(source.toFile());
            if (src == null) {
                return Files.readAllBytes(source); // format not decodable by ImageIO
            }
            if (src.getWidth() <= width) {
                return Files.readAllBytes(source); // never upscale
            }

            int targetH = Math.max(1, Math.round((float) src.getHeight() * width / src.getWidth()));
            java.awt.image.BufferedImage scaled = highQualityScale(src, width, targetH);
            // Small card/thumbnail sizes: apply a gentle low-pass so sensor grain
            // reads as smooth instead of noisy. Larger sizes keep full detail.
            if (width <= 700) {
                scaled = softSmooth(scaled);
            }

            java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
            if (ext.equals("png")) {
                javax.imageio.ImageIO.write(scaled, "png", baos);
            } else {
                writeJpeg(scaled, baos, 0.92f);
            }
            byte[] out = baos.toByteArray();

            Files.createDirectories(cache.getParent());
            Files.write(cache, out);
            return out;
        } catch (Exception e) {
            // graceful fallback: serve the original if we can still read it
            try {
                if (source != null && Files.exists(source)) {
                    return Files.readAllBytes(source);
                }
            } catch (IOException ignored) {
                // fall through
            }
            throw new RuntimeException("Failed to resize image: " + e.getMessage(), e);
        }
    }

    /** Progressive (step-halving) downscale for artifact-free quality. */
    private static java.awt.image.BufferedImage highQualityScale(java.awt.image.BufferedImage img, int targetW, int targetH) {
        int type = img.getTransparency() == java.awt.Transparency.OPAQUE
                ? java.awt.image.BufferedImage.TYPE_INT_RGB
                : java.awt.image.BufferedImage.TYPE_INT_ARGB;
        java.awt.image.BufferedImage cur = img;
        int curW = img.getWidth();
        int curH = img.getHeight();
        while (curW / 2 >= targetW) {
            curW /= 2;
            curH = Math.max(targetH, curH / 2);
            cur = drawScaled(cur, curW, curH, type);
        }
        return drawScaled(cur, targetW, targetH, type);
    }

    private static java.awt.image.BufferedImage drawScaled(java.awt.image.BufferedImage src, int w, int h, int type) {
        java.awt.image.BufferedImage out = new java.awt.image.BufferedImage(w, h, type);
        java.awt.Graphics2D g = out.createGraphics();
        g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(java.awt.RenderingHints.KEY_RENDERING, java.awt.RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
        g.drawImage(src, 0, 0, w, h, null);
        g.dispose();
        return out;
    }

    /** Gentle low-pass (cross-shaped kernel) to soften high-frequency grain. */
    private static java.awt.image.BufferedImage softSmooth(java.awt.image.BufferedImage img) {
        float[] kernel = {
            0f,     1f / 8f, 0f,
            1f / 8f, 4f / 8f, 1f / 8f,
            0f,     1f / 8f, 0f,
        };
        java.awt.image.ConvolveOp op = new java.awt.image.ConvolveOp(
            new java.awt.image.Kernel(3, 3, kernel),
            java.awt.image.ConvolveOp.EDGE_NO_OP,
            null);
        java.awt.image.BufferedImage out =
            new java.awt.image.BufferedImage(img.getWidth(), img.getHeight(), img.getType());
        op.filter(img, out);
        return out;
    }

    private static void writeJpeg(java.awt.image.BufferedImage img, java.io.OutputStream os, float quality) throws IOException {
        javax.imageio.ImageWriter writer = javax.imageio.ImageIO.getImageWritersByFormatName("jpeg").next();
        javax.imageio.ImageWriteParam params = writer.getDefaultWriteParam();
        params.setCompressionMode(javax.imageio.ImageWriteParam.MODE_EXPLICIT);
        params.setCompressionQuality(quality);
        try (javax.imageio.stream.ImageOutputStream ios = javax.imageio.ImageIO.createImageOutputStream(os)) {
            writer.setOutput(ios);
            writer.write(null, new javax.imageio.IIOImage(img, null, null), params);
        } finally {
            writer.dispose();
        }
    }

    public List<Map<String, String>> listFileAssets() {
        try {
            Path root = Paths.get(uploadDir).toAbsolutePath().normalize();
            if (!Files.exists(root)) {
                return List.of();
            }

            List<Map<String, String>> assets = new ArrayList<>();
            try (var stream = Files.walk(root)) {
                stream.filter(Files::isRegularFile)
                        .forEach(path -> {
                            try {
                                String filename = path.getFileName().toString();
                                String extension = safeExtension(filename);
                                boolean isDocument = DOCUMENT_EXTENSIONS.contains(extension);
                                if (!isDocument) {
                                    return;
                                }

                                Path relative = root.relativize(path);
                                String relativeUrl = relative.toString().replace('\\', '/');
                                String url = baseUrl + "/uploads/" + relativeUrl;
                                long sizeBytes = Files.size(path);
                                String insertedAt = Files.getLastModifiedTime(path).toInstant().toString();

                                assets.add(Map.of(
                                        "name", filename,
                                        "url", url,
                                        "path", relativeUrl,
                                        "extension", extension,
                                        "sizeBytes", Long.toString(sizeBytes),
                                        "insertedAt", insertedAt));
                            } catch (Exception ignored) {
                            }
                        });
            }

            assets.sort(
                    Comparator.comparing((Map<String, String> item) -> item.getOrDefault("insertedAt", "")).reversed());
            return assets;
        } catch (IOException e) {
            throw new RuntimeException("Failed to list file assets", e);
        }
    }

    public String uploadSharedFile(MultipartFile file) {
        try {
            if (file.isEmpty()) {
                throw new RuntimeException("File is empty");
            }

            String original = file.getOriginalFilename() != null ? file.getOriginalFilename() : "document";
            String extension = safeExtension(original);
            if (!DOCUMENT_EXTENSIONS.contains(extension)) {
                throw new RuntimeException("Invalid document format. Allowed: pdf, doc, docx, xlsx, xls");
            }
            if (file.getSize() > MAX_DOCUMENT_SIZE_BYTES) {
                throw new RuntimeException("File is too large. Max size is 120MB");
            }

            String filename = normalizeFilename(original);

            Path uploadPath = Paths.get(uploadDir, "shared-files");
            Files.createDirectories(uploadPath);
            Files.copy(file.getInputStream(), uploadPath.resolve(filename), StandardCopyOption.REPLACE_EXISTING);
            return baseUrl + "/uploads/shared-files/" + filename;
        } catch (IOException e) {
            throw new RuntimeException("Failed to upload shared file", e);
        }
    }

    public void deleteSharedImage(String relativePath) {
        deleteSharedAsset(relativePath, IMAGE_EXTENSIONS, "image");
    }

    public void deleteSharedFile(String relativePath) {
        deleteSharedAsset(relativePath, DOCUMENT_EXTENSIONS, "file");
    }

    private void deleteSharedAsset(String relativePath, List<String> allowedExtensions, String assetType) {
        try {
            if (relativePath == null || relativePath.trim().isEmpty()) {
                throw new RuntimeException("Missing asset path");
            }

            Path root = Paths.get(uploadDir).toAbsolutePath().normalize();
            Path target = root.resolve(relativePath).normalize();

            // Prevent path traversal outside uploads root
            if (!target.startsWith(root)) {
                throw new RuntimeException("Invalid asset path");
            }

            String extension = safeExtension(target.getFileName().toString());
            if (!allowedExtensions.contains(extension)) {
                throw new RuntimeException("Invalid " + assetType + " format");
            }

            if (Files.exists(target)) {
                Files.delete(target);
            }
        } catch (IOException e) {
            throw new RuntimeException("Failed to delete shared " + assetType, e);
        }
    }

    // ---- Historical milestones ----
    @Transactional(readOnly = true)
    @Cacheable(value = "investorContent", key = "'historicalMilestones'")
    public List<HistoricalMilestoneDTO> getHistoricalMilestones() {
        return historicalMilestoneRepository.findAllByActiveTrueOrderByDisplayOrderAscMilestoneYearAsc()
                .stream().map(this::toMilestoneDTO).collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    @Cacheable(value = "investorContent", key = "'historicalMilestone:' + #id")
    public HistoricalMilestoneDTO getHistoricalMilestoneById(Long id) {
        return historicalMilestoneRepository.findById(id)
                .map(this::toMilestoneDTO)
                .orElseThrow(() -> new ResourceNotFoundException("HistoricalMilestone", "id", id));
    }

    @CacheEvict(value = "investorContent", allEntries = true)
    public HistoricalMilestoneDTO createHistoricalMilestone(HistoricalMilestoneDTO dto) {
        HistoricalMilestone e = HistoricalMilestone.builder()
                .title(dto.getTitle())
                .description(dto.getDescription() != null ? dto.getDescription() : "")
                .milestoneYear(
                        dto.getMilestoneYear() != null ? dto.getMilestoneYear() : java.time.Year.now().getValue())
                .displayOrder(dto.getDisplayOrder() != null ? dto.getDisplayOrder() : 0)
                .imageUrl(dto.getImageUrl() != null ? dto.getImageUrl() : "")
                .contentHtml(dto.getContentHtml() != null ? dto.getContentHtml() : "")
                .eventTitle(dto.getEventTitle() != null ? dto.getEventTitle() : "")
                .active(true)
                .build();
        return toMilestoneDTO(historicalMilestoneRepository.save(e));
    }

    @CacheEvict(value = "investorContent", allEntries = true)
    public HistoricalMilestoneDTO updateHistoricalMilestone(Long id, HistoricalMilestoneDTO dto) {
        HistoricalMilestone e = historicalMilestoneRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("HistoricalMilestone", "id", id));
        if (dto.getTitle() != null)
            e.setTitle(dto.getTitle());
        if (dto.getDescription() != null)
            e.setDescription(dto.getDescription());
        if (dto.getMilestoneYear() != null)
            e.setMilestoneYear(dto.getMilestoneYear());
        if (dto.getDisplayOrder() != null)
            e.setDisplayOrder(dto.getDisplayOrder());
        if (dto.getImageUrl() != null)
            e.setImageUrl(dto.getImageUrl());
        if (dto.getContentHtml() != null)
            e.setContentHtml(dto.getContentHtml());
        if (dto.getEventTitle() != null)
            e.setEventTitle(dto.getEventTitle());
        return toMilestoneDTO(historicalMilestoneRepository.save(e));
    }

    @CacheEvict(value = "investorContent", allEntries = true)
    public void deleteHistoricalMilestone(Long id) {
        HistoricalMilestone e = historicalMilestoneRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("HistoricalMilestone", "id", id));
        e.setActive(false);
        historicalMilestoneRepository.save(e);
    }

    // ---- Board members ----
    @Transactional(readOnly = true)
    @Cacheable(value = "investorContent", key = "'boardMembers'")
    public List<BoardMemberDTO> getBoardMembers() {
        return boardMemberRepository.findAllByActiveTrueOrderByDisplayOrderAsc()
                .stream().map(this::toBoardMemberDTO).collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    @Cacheable(value = "investorContent", key = "'boardMember:' + #id")
    public BoardMemberDTO getBoardMemberById(Long id) {
        return boardMemberRepository.findById(id)
                .map(this::toBoardMemberDTO)
                .orElseThrow(() -> new ResourceNotFoundException("BoardMember", "id", id));
    }

    @CacheEvict(value = "investorContent", allEntries = true)
    public BoardMemberDTO createBoardMember(BoardMemberDTO dto) {
        BoardMember e = BoardMember.builder()
                .fullName(dto.getFullName()).role(dto.getRole()).bio(dto.getBio())
                .cvDocumentUrl(dto.getCvDocumentUrl() != null ? dto.getCvDocumentUrl() : "")
                .photoUrl(dto.getPhotoUrl() != null ? dto.getPhotoUrl() : "")
                .displayOrder(dto.getDisplayOrder() != null ? dto.getDisplayOrder() : 0)
                .active(true).build();
        return toBoardMemberDTO(boardMemberRepository.save(e));
    }

    @CacheEvict(value = "investorContent", allEntries = true)
    public BoardMemberDTO updateBoardMember(Long id, BoardMemberDTO dto) {
        BoardMember e = boardMemberRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("BoardMember", "id", id));
        if (dto.getFullName() != null)
            e.setFullName(dto.getFullName());
        if (dto.getRole() != null)
            e.setRole(dto.getRole());
        if (dto.getBio() != null)
            e.setBio(dto.getBio());
        if (dto.getCvDocumentUrl() != null)
            e.setCvDocumentUrl(dto.getCvDocumentUrl());
        if (dto.getPhotoUrl() != null)
            e.setPhotoUrl(dto.getPhotoUrl());
        if (dto.getDisplayOrder() != null)
            e.setDisplayOrder(dto.getDisplayOrder());
        return toBoardMemberDTO(boardMemberRepository.save(e));
    }

    @CacheEvict(value = "investorContent", allEntries = true)
    public void deleteBoardMember(Long id) {
        BoardMember e = boardMemberRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("BoardMember", "id", id));
        e.setActive(false);
        boardMemberRepository.save(e);
    }

    @CacheEvict(value = "investorContent", allEntries = true)
    public BoardMemberDTO uploadBoardMemberFile(Long id, MultipartFile file, String field) {
        try {
            String original = file.getOriginalFilename() != null ? file.getOriginalFilename() : "file";
            String filename = original.replaceAll("[^a-zA-Z0-9._-]", "_");
            Path uploadPath = Paths.get(uploadDir, "board-members", String.valueOf(id));
            Files.createDirectories(uploadPath);
            Files.copy(file.getInputStream(), uploadPath.resolve(filename), StandardCopyOption.REPLACE_EXISTING);
            String url = baseUrl + "/uploads/board-members/" + id + "/" + filename;
            BoardMemberDTO dto = new BoardMemberDTO();
            if ("photo".equals(field))
                dto.setPhotoUrl(url);
            else
                dto.setCvDocumentUrl(url);
            return updateBoardMember(id, dto);
        } catch (IOException ex) {
            throw new RuntimeException("Failed to upload board member file", ex);
        }
    }

    // ---- Corporate governance reports ----
    @Transactional(readOnly = true)
    @Cacheable(value = "investorContent", key = "'corporateGovernanceReports'")
    public List<CorporateGovernanceReportDTO> getCorporateGovernanceReports() {
        return corporateGovernanceReportRepository.findAllByOrderByReportYearDesc()
                .stream().map(this::toGovernanceReportDTO).collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    @Cacheable(value = "investorContent", key = "'corporateGovernanceReport:' + #id")
    public CorporateGovernanceReportDTO getCorporateGovernanceReportById(Long id) {
        return corporateGovernanceReportRepository.findById(id)
                .map(this::toGovernanceReportDTO)
                .orElseThrow(() -> new ResourceNotFoundException("CorporateGovernanceReport", "id", id));
    }

    @Transactional
    @CacheEvict(value = "investorContent", allEntries = true)
    public CorporateGovernanceReportDTO createCorporateGovernanceReport(CorporateGovernanceReportDTO dto) {
        CorporateGovernanceReport entity = CorporateGovernanceReport.builder()
                .title(dto.getTitle())
                .documentUrl(dto.getDocumentUrl() != null ? dto.getDocumentUrl() : "#")
                .reportYear(dto.getReportYear())
                .language(dto.getLanguage() != null ? dto.getLanguage() : "pt")
                .build();
        return toGovernanceReportDTO(corporateGovernanceReportRepository.save(entity));
    }

    @Transactional
    @CacheEvict(value = "investorContent", allEntries = true)
    public CorporateGovernanceReportDTO updateCorporateGovernanceReport(Long id, CorporateGovernanceReportDTO dto) {
        CorporateGovernanceReport entity = corporateGovernanceReportRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("CorporateGovernanceReport", "id", id));
        if (dto.getTitle() != null)
            entity.setTitle(dto.getTitle());
        if (dto.getDocumentUrl() != null)
            entity.setDocumentUrl(dto.getDocumentUrl());
        if (dto.getReportYear() != null)
            entity.setReportYear(dto.getReportYear());
        if (dto.getLanguage() != null)
            entity.setLanguage(dto.getLanguage());
        return toGovernanceReportDTO(corporateGovernanceReportRepository.save(entity));
    }

    @Transactional
    @CacheEvict(value = "investorContent", allEntries = true)
    public void deleteCorporateGovernanceReport(Long id) {
        corporateGovernanceReportRepository.deleteById(id);
    }

    public String uploadCorporateGovernanceReportFile(MultipartFile file, Long id) {
        try {
            Path uploadPath = Paths.get(uploadDir, "corporate-governance-reports", String.valueOf(id));
            Files.createDirectories(uploadPath);
            String originalName = file.getOriginalFilename();
            String filename = (originalName != null ? originalName : "document").replaceAll("[^a-zA-Z0-9._-]", "_");
            Files.copy(file.getInputStream(), uploadPath.resolve(filename), StandardCopyOption.REPLACE_EXISTING);
            return baseUrl + "/uploads/corporate-governance-reports/" + id + "/" + filename;
        } catch (IOException e) {
            throw new RuntimeException("Failed to store file: " + e.getMessage(), e);
        }
    }

    // ---- Financial statements ----
    @Transactional(readOnly = true)
    @Cacheable(value = "investorContent", key = "'financialStatements:' + (#fromYear != null ? #fromYear : 'all') + ':' + (#toYear != null ? #toYear : 'all') + ':' + (#type != null ? #type : 'all')")
    public List<FinancialStatementDTO> getFinancialStatements(Integer fromYear, Integer toYear, String type) {
        List<FinancialStatement> list;

        if (type != null && !type.isBlank()) {
            list = (fromYear != null && toYear != null)
                    ? financialStatementRepository.findByStatementTypeAndYearBetweenOrderByYearDesc(type, fromYear,
                            toYear)
                    : financialStatementRepository.findByStatementTypeOrderByYearDesc(type);
        } else {
            list = (fromYear != null && toYear != null)
                    ? financialStatementRepository.findByYearBetweenOrderByYearDesc(fromYear, toYear)
                    : financialStatementRepository.findAllByOrderByYearDesc();
        }

        return list.stream().map(this::toFinancialStatementDTO).collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    @Cacheable(value = "investorContent", key = "'financialStatement:' + #id")
    public FinancialStatementDTO getFinancialStatementById(Long id) {
        return financialStatementRepository.findById(id)
                .map(this::toFinancialStatementDTO)
                .orElseThrow(() -> new ResourceNotFoundException("FinancialStatement", "id", id));
    }

    @Transactional
    @CacheEvict(value = "investorContent", allEntries = true)
    public FinancialStatementDTO createFinancialStatement(FinancialStatementDTO dto) {
        FinancialStatement entity = FinancialStatement.builder()
                .year(dto.getYear())
                .title(dto.getTitle())
                .documentUrl(
                        dto.getDocumentUrl() != null && !dto.getDocumentUrl().isBlank() ? dto.getDocumentUrl() : "#")
                .statementType(dto.getStatementType())
                .language(dto.getLanguage() != null && !dto.getLanguage().isBlank() ? dto.getLanguage() : "pt")
                .build();
        return toFinancialStatementDTO(financialStatementRepository.save(entity));
    }

    @Transactional
    @CacheEvict(value = "investorContent", allEntries = true)
    public FinancialStatementDTO updateFinancialStatement(Long id, FinancialStatementDTO dto) {
        FinancialStatement entity = financialStatementRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("FinancialStatement", "id", id));
        if (dto.getYear() != null)
            entity.setYear(dto.getYear());
        if (dto.getTitle() != null && !dto.getTitle().isBlank())
            entity.setTitle(dto.getTitle());
        if (dto.getDocumentUrl() != null && !dto.getDocumentUrl().isBlank())
            entity.setDocumentUrl(dto.getDocumentUrl());
        if (dto.getStatementType() != null && !dto.getStatementType().isBlank())
            entity.setStatementType(dto.getStatementType());
        if (dto.getLanguage() != null && !dto.getLanguage().isBlank())
            entity.setLanguage(dto.getLanguage());
        return toFinancialStatementDTO(financialStatementRepository.save(entity));
    }

    @Transactional
    @CacheEvict(value = "investorContent", allEntries = true)
    public void deleteFinancialStatement(Long id) {
        financialStatementRepository.deleteById(id);
    }

    public String uploadFinancialStatementFile(MultipartFile file, Long id) {
        try {
            Path uploadPath = Paths.get(uploadDir, "financial-statements", String.valueOf(id));
            Files.createDirectories(uploadPath);
            String originalName = file.getOriginalFilename();
            String filename = (originalName != null ? originalName : "document").replaceAll("[^a-zA-Z0-9._-]", "_");
            Files.copy(file.getInputStream(), uploadPath.resolve(filename), StandardCopyOption.REPLACE_EXISTING);
            return baseUrl + "/uploads/financial-statements/" + id + "/" + filename;
        } catch (IOException e) {
            throw new RuntimeException("Failed to store file: " + e.getMessage(), e);
        }
    }

    // ---- Investor Documents ----
    @Transactional(readOnly = true)
    @Cacheable(value = "investorContent", key = "'investorDocuments'")
    public List<InvestorDocumentDTO> getInvestorDocuments() {
        return investorDocumentRepository.findAllByOrderByYearDescCreatedAtDesc()
                .stream().map(this::toInvestorDocumentDTO).collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    @Cacheable(value = "investorContent", key = "'investorDocument:' + #id")
    public InvestorDocumentDTO getInvestorDocumentById(Long id) {
        return investorDocumentRepository.findById(id)
                .map(this::toInvestorDocumentDTO)
                .orElseThrow(() -> new ResourceNotFoundException("InvestorDocument", "id", id));
    }

    @Transactional
    @CacheEvict(value = "investorContent", allEntries = true)
    public InvestorDocumentDTO createInvestorDocument(InvestorDocumentDTO dto) {
        InvestorDocument entity = InvestorDocument.builder()
                .title(dto.getTitle())
                .documentUrl(dto.getDocumentUrl() != null && !dto.getDocumentUrl().isBlank() ? dto.getDocumentUrl() : "#")
                .year(dto.getYear())
                .category(dto.getCategory() != null ? dto.getCategory() : "Documento")
                .build();
        return toInvestorDocumentDTO(investorDocumentRepository.save(entity));
    }

    @Transactional
    @CacheEvict(value = "investorContent", allEntries = true)
    public InvestorDocumentDTO updateInvestorDocument(Long id, InvestorDocumentDTO dto) {
        InvestorDocument entity = investorDocumentRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("InvestorDocument", "id", id));
        if (dto.getTitle() != null && !dto.getTitle().isBlank())
            entity.setTitle(dto.getTitle());
        if (dto.getDocumentUrl() != null && !dto.getDocumentUrl().isBlank())
            entity.setDocumentUrl(dto.getDocumentUrl());
        if (dto.getYear() != null)
            entity.setYear(dto.getYear());
        if (dto.getCategory() != null)
            entity.setCategory(dto.getCategory());
        return toInvestorDocumentDTO(investorDocumentRepository.save(entity));
    }

    @Transactional
    @CacheEvict(value = "investorContent", allEntries = true)
    public void deleteInvestorDocument(Long id) {
        investorDocumentRepository.deleteById(id);
    }

    public String uploadInvestorDocumentFile(MultipartFile file, Long id) {
        try {
            Path uploadPath = Paths.get(uploadDir, "investor-documents", String.valueOf(id));
            Files.createDirectories(uploadPath);
            String originalName = file.getOriginalFilename();
            String filename = (originalName != null ? originalName : "document").replaceAll("[^a-zA-Z0-9._-]", "_");
            Files.copy(file.getInputStream(), uploadPath.resolve(filename), StandardCopyOption.REPLACE_EXISTING);
            return baseUrl + "/uploads/investor-documents/" + id + "/" + filename;
        } catch (IOException e) {
            throw new RuntimeException("Failed to store file: " + e.getMessage(), e);
        }
    }

    private InvestorDocumentDTO toInvestorDocumentDTO(InvestorDocument e) {
        return InvestorDocumentDTO.builder()
                .id(e.getId())
                .title(e.getTitle())
                .documentUrl(e.getDocumentUrl())
                .year(e.getYear())
                .category(e.getCategory())
                .createdAt(e.getCreatedAt())
                .build();
    }

    // ---- Business indicators ----
    @Transactional(readOnly = true)
    @Cacheable(value = "investorContent", key = "'businessIndicators:' + (#category != null ? #category : 'all')")
    public List<BusinessIndicatorDTO> getBusinessIndicators(String category) {
        List<BusinessIndicator> list = category != null && !category.isBlank()
                ? businessIndicatorRepository.findByCategoryOrderByPeriodYearDesc(category.trim())
                : businessIndicatorRepository.findAllByOrderByPeriodYearDescPeriodQuarterDesc();
        return list.stream().map(this::toBusinessIndicatorDTO).collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    @Cacheable(value = "investorContent", key = "'businessIndicator:' + #id")
    public BusinessIndicatorDTO getBusinessIndicatorById(Long id) {
        return businessIndicatorRepository.findById(id)
                .map(this::toBusinessIndicatorDTO)
                .orElseThrow(() -> new ResourceNotFoundException("BusinessIndicator", "id", id));
    }

    @Transactional
    @CacheEvict(value = "investorContent", allEntries = true)
    public BusinessIndicatorDTO createBusinessIndicator(BusinessIndicatorDTO dto) {
        BusinessIndicator entity = BusinessIndicator.builder()
                .title(dto.getTitle())
                .indicatorValue(dto.getIndicatorValue())
                .numericValue(dto.getNumericValue())
                .periodYear(dto.getPeriodYear() != null ? dto.getPeriodYear() : java.time.LocalDateTime.now().getYear())
                .periodQuarter(dto.getPeriodQuarter())
                .category(dto.getCategory() != null ? dto.getCategory() : "Outro")
                .unit(dto.getUnit())
                .build();
        return toBusinessIndicatorDTO(businessIndicatorRepository.save(entity));
    }

    @Transactional
    @CacheEvict(value = "investorContent", allEntries = true)
    public BusinessIndicatorDTO updateBusinessIndicator(Long id, BusinessIndicatorDTO dto) {
        BusinessIndicator entity = businessIndicatorRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("BusinessIndicator", "id", id));
        if (dto.getTitle() != null)
            entity.setTitle(dto.getTitle());
        if (dto.getIndicatorValue() != null)
            entity.setIndicatorValue(dto.getIndicatorValue());
        if (dto.getNumericValue() != null)
            entity.setNumericValue(dto.getNumericValue());
        if (dto.getPeriodYear() != null)
            entity.setPeriodYear(dto.getPeriodYear());
        if (dto.getPeriodQuarter() != null)
            entity.setPeriodQuarter(dto.getPeriodQuarter());
        if (dto.getCategory() != null)
            entity.setCategory(dto.getCategory());
        if (dto.getUnit() != null)
            entity.setUnit(dto.getUnit());
        return toBusinessIndicatorDTO(businessIndicatorRepository.save(entity));
    }

    @Transactional
    @CacheEvict(value = "investorContent", allEntries = true)
    public void deleteBusinessIndicator(Long id) {
        businessIndicatorRepository.deleteById(id);
    }

    // ---- Communications ----
    @Transactional(readOnly = true)
    @Cacheable(value = "investorContent", key = "'communications:' + (#type != null ? #type : 'all') + ':' + (#section != null ? #section : 'all')")
    public List<CommunicationDTO> getCommunications(String type, String section) {
        List<Communication> list;
        if (section != null && !section.isBlank()) {
            list = communicationRepository.findBySectionAndActiveTrueOrderByPublishedAtDesc(section.trim());
        } else if (type != null && !type.isBlank()) {
            list = communicationRepository.findByCommunicationTypeAndActiveTrueOrderByPublishedAtDesc(type.trim());
        } else {
            list = communicationRepository.findAllByActiveTrueOrderByPublishedAtDesc();
        }
        return list.stream().map(this::toCommunicationDTO).collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    @Cacheable(value = "investorContent", key = "'communication:' + #id")
    public CommunicationDTO getCommunicationById(Long id) {
        return communicationRepository.findById(id)
                .map(this::toCommunicationDTO)
                .orElseThrow(() -> new ResourceNotFoundException("Communication", "id", id));
    }

    @Transactional
    @CacheEvict(value = "investorContent", allEntries = true)
    public CommunicationDTO createCommunication(CommunicationDTO dto) {
        Communication entity = Communication.builder()
                .title(dto.getTitle())
                .communicationType(dto.getCommunicationType())
                .summary(dto.getSummary())
                .documentUrl(dto.getDocumentUrl())
                .publishedAt(dto.getPublishedAt() != null ? dto.getPublishedAt() : java.time.LocalDateTime.now())
                .slugId(dto.getSlugId())
                .category(dto.getCategory())
                .contentHtml(dto.getContentHtml())
                .imageUrl(dto.getImageUrl())
                .author(dto.getAuthor())
                .displaySections(dto.getDisplaySections() != null && !dto.getDisplaySections().isBlank()
                        ? dto.getDisplaySections()
                        : "HOME,COMUNICADOS")
                .active(true)
                .build();
        return toCommunicationDTO(communicationRepository.save(entity));
    }

    @Transactional
    @CacheEvict(value = "investorContent", allEntries = true)
    public CommunicationDTO updateCommunication(Long id, CommunicationDTO dto) {
        Communication entity = communicationRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Communication", "id", id));
        entity.setTitle(dto.getTitle());
        entity.setCommunicationType(dto.getCommunicationType());
        entity.setSummary(dto.getSummary());
        entity.setDocumentUrl(dto.getDocumentUrl());
        if (dto.getPublishedAt() != null)
            entity.setPublishedAt(dto.getPublishedAt());
        entity.setSlugId(dto.getSlugId());
        entity.setCategory(dto.getCategory());
        entity.setContentHtml(dto.getContentHtml());
        entity.setImageUrl(dto.getImageUrl());
        entity.setAuthor(dto.getAuthor());
        if (dto.getDisplaySections() != null && !dto.getDisplaySections().isBlank()) {
            entity.setDisplaySections(dto.getDisplaySections());
        }
        return toCommunicationDTO(communicationRepository.save(entity));
    }

    @Transactional
    @CacheEvict(value = "investorContent", allEntries = true)
    public void deleteCommunication(Long id) {
        Communication entity = communicationRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Communication", "id", id));
        entity.setActive(false);
        communicationRepository.save(entity);
    }

    // ---- Communication categories (JSON file-based) ----

    @Cacheable(value = "investorContent", key = "'communicationCategories'")
    public CommunicationCategoriesDTO getCommunicationCategories() {
        return readJson("communication_categories.json", CommunicationCategoriesDTO.class);
    }

    /**
     * Saves the category list. A category whose name changed (same id) is also
     * renamed on every communication, so no news item keeps a stale category.
     */
    @Transactional
    @CacheEvict(value = "investorContent", allEntries = true)
    public CommunicationCategoriesDTO saveCommunicationCategories(CommunicationCategoriesDTO dto) {
        List<CommunicationCategoriesDTO.CategoryDTO> cleaned = new ArrayList<>();
        java.util.Set<String> names = new java.util.HashSet<>();
        boolean featuredSeen = false;
        for (CommunicationCategoriesDTO.CategoryDTO c : dto.getCategories() != null ? dto.getCategories() : List.<CommunicationCategoriesDTO.CategoryDTO>of()) {
            String name = c.getName() != null ? c.getName().trim() : "";
            if (name.isEmpty()) continue;
            if (name.length() > 100)
                throw new BadRequestException("O nome da categoria excede 100 caracteres: " + name);
            if (!names.add(name.toLowerCase(Locale.ROOT)))
                throw new BadRequestException("Categoria duplicada: " + name);
            String id = c.getId() != null && !c.getId().isBlank() ? c.getId() : UUID.randomUUID().toString();
            // Only one category can be the featured one
            boolean featured = c.isFeatured() && !featuredSeen;
            featuredSeen |= featured;
            cleaned.add(new CommunicationCategoriesDTO.CategoryDTO(id, name, featured));
        }

        CommunicationCategoriesDTO current = readJson("communication_categories.json", CommunicationCategoriesDTO.class);
        if (current != null && current.getCategories() != null) {
            Map<String, String> oldNames = current.getCategories().stream()
                    .filter(c -> c.getId() != null && c.getName() != null)
                    .collect(Collectors.toMap(CommunicationCategoriesDTO.CategoryDTO::getId,
                            CommunicationCategoriesDTO.CategoryDTO::getName, (a, b) -> a));
            List<CommunicationCategoriesDTO.CategoryDTO> renamed = cleaned.stream()
                    .filter(c -> oldNames.containsKey(c.getId()) && !oldNames.get(c.getId()).equals(c.getName()))
                    .collect(Collectors.toList());
            // Two passes through a temporary name so swapping two names never merges their items
            for (CommunicationCategoriesDTO.CategoryDTO c : renamed)
                communicationRepository.renameCategory(oldNames.get(c.getId()), "__rename__" + c.getId());
            for (CommunicationCategoriesDTO.CategoryDTO c : renamed)
                communicationRepository.renameCategory("__rename__" + c.getId(), c.getName());
        }

        dto.setCategories(cleaned);
        dto.setUpdatedAt(java.time.LocalDate.now().toString());
        writeJson("communication_categories.json", dto);
        return dto;
    }

    // ---- Events ----
    @Transactional(readOnly = true)
    @Cacheable(value = "investorContent", key = "'events:' + (#upcomingOnly != null ? #upcomingOnly : 'all')")
    public List<EventDTO> getEvents(Boolean upcomingOnly) {
        List<Event> list = Boolean.TRUE.equals(upcomingOnly)
                ? eventRepository.findByEventDateAfterAndActiveTrueOrderByEventDateAsc(LocalDateTime.now())
                : eventRepository.findAllByActiveTrueOrderByEventDateAsc();
        return list.stream().map(this::toEventDTO).collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    @Cacheable(value = "investorContent", key = "'event:' + #id")
    public EventDTO getEventById(Long id) {
        return eventRepository.findById(id)
                .map(this::toEventDTO)
                .orElseThrow(() -> new ResourceNotFoundException("Event", "id", id));
    }

    @Transactional
    @CacheEvict(value = "investorContent", allEntries = true)
    public EventDTO createEvent(EventDTO dto) {
        Event entity = Event.builder()
                .title(dto.getTitle())
                .description(dto.getDescription())
                .eventDate(dto.getEventDate())
                .endDate(dto.getEndDate())
                .location(dto.getLocation())
                .eventType(dto.getEventType())
                .active(true)
                .build();
        return toEventDTO(eventRepository.save(entity));
    }

    @Transactional
    @CacheEvict(value = "investorContent", allEntries = true)
    public EventDTO updateEvent(Long id, EventDTO dto) {
        Event entity = eventRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Event", "id", id));
        entity.setTitle(dto.getTitle());
        entity.setDescription(dto.getDescription());
        entity.setEventDate(dto.getEventDate());
        entity.setEndDate(dto.getEndDate());
        entity.setLocation(dto.getLocation());
        entity.setEventType(dto.getEventType());
        return toEventDTO(eventRepository.save(entity));
    }

    @Transactional
    @CacheEvict(value = "investorContent", allEntries = true)
    public void deleteEvent(Long id) {
        Event entity = eventRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Event", "id", id));
        entity.setActive(false);
        eventRepository.save(entity);
    }

    // ---- Subsidiaries ----
    @Transactional(readOnly = true)
    @Cacheable(value = "investorContent", key = "'subsidiaries'")
    public List<SubsidiaryDTO> getSubsidiaries() {
        return subsidiaryRepository.findAllByActiveTrueOrderByEntityNameAsc()
                .stream().map(this::toSubsidiaryDTO).collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    @Cacheable(value = "investorContent", key = "'subsidiary:' + #id")
    public SubsidiaryDTO getSubsidiaryById(Long id) {
        return subsidiaryRepository.findById(id)
                .map(this::toSubsidiaryDTO)
                .orElseThrow(() -> new ResourceNotFoundException("Subsidiary", "id", id));
    }

    // ---- General Assembly documents ----
    @Transactional(readOnly = true)
    @Cacheable(value = "investorContent", key = "'generalAssemblyDocuments'")
    public List<GeneralAssemblyDocumentDTO> getGeneralAssemblyDocuments() {
        return generalAssemblyDocumentRepository.findAllByOrderByAssemblyYearDesc()
                .stream().map(this::toGeneralAssemblyDocumentDTO).collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    @Cacheable(value = "investorContent", key = "'generalAssemblyDocument:' + #id")
    public GeneralAssemblyDocumentDTO getGeneralAssemblyDocumentById(Long id) {
        return generalAssemblyDocumentRepository.findById(id)
                .map(this::toGeneralAssemblyDocumentDTO)
                .orElseThrow(() -> new ResourceNotFoundException("GeneralAssemblyDocument", "id", id));
    }

    // ---- General Assemblies ----
    @Transactional(readOnly = true)
    @Cacheable(value = "investorContent", key = "'generalAssemblies:' + (#assemblyType != null ? #assemblyType : 'all')")
    public List<GeneralAssemblyDTO> getGeneralAssemblies(String assemblyType) {
        List<GeneralAssembly> list = assemblyType != null && !assemblyType.isBlank()
                ? generalAssemblyRepository
                        .findAllByActiveTrueAndAssemblyTypeOrderByMeetingYearDesc(assemblyType.trim())
                : generalAssemblyRepository.findAllByActiveTrueOrderByMeetingYearDesc();
        return list.stream().map(this::toGeneralAssemblyDTO).collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    @Cacheable(value = "investorContent", key = "'generalAssembly:' + #id")
    public GeneralAssemblyDTO getGeneralAssemblyById(Long id) {
        return generalAssemblyRepository.findById(id)
                .map(this::toGeneralAssemblyDTO)
                .orElseThrow(() -> new ResourceNotFoundException("GeneralAssembly", "id", id));
    }

    @Transactional(readOnly = true)
    @Cacheable(value = "investorContent", key = "'generalAssemblyBySlug:' + #slugId")
    public GeneralAssemblyDTO getGeneralAssemblyBySlug(String slugId) {
        return generalAssemblyRepository.findBySlugId(slugId)
                .map(this::toGeneralAssemblyDTO)
                .orElseThrow(() -> new ResourceNotFoundException("GeneralAssembly", "slugId", slugId));
    }

    // ---- General Assembly CRUD ----

    @Transactional
    @CacheEvict(value = "investorContent", allEntries = true)
    public GeneralAssemblyDTO createGeneralAssembly(GeneralAssemblyDTO dto) {
        GeneralAssembly entity = GeneralAssembly.builder()
                .slugId(dto.getSlugId() != null ? dto.getSlugId() : UUID.randomUUID().toString())
                .title(dto.getTitle())
                .meetingYear(dto.getMeetingYear())
                .meetingDate(dto.getMeetingDate())
                .status(dto.getStatus() != null ? dto.getStatus() : "Realizada")
                .assemblyType(dto.getAssemblyType() != null ? dto.getAssemblyType() : "Ordinária")
                .summary(dto.getSummary())
                .displayOrder(dto.getDisplayOrder() != null ? dto.getDisplayOrder() : 0)
                .active(true)
                .build();
        if (dto.getAgendaItems() != null) {
            for (int i = 0; i < dto.getAgendaItems().size(); i++) {
                final int order = i;
                GeneralAssemblyAgendaItem item = GeneralAssemblyAgendaItem.builder()
                        .assembly(entity).itemText(dto.getAgendaItems().get(i)).displayOrder(order).build();
                entity.getAgendaItems().add(item);
            }
        }
        return toGeneralAssemblyDTO(generalAssemblyRepository.save(entity));
    }

    @Transactional
    @CacheEvict(value = "investorContent", allEntries = true)
    public GeneralAssemblyDTO updateGeneralAssembly(Long id, GeneralAssemblyDTO dto) {
        GeneralAssembly entity = generalAssemblyRepository.findByIdWithAgendaItems(id)
                .orElseThrow(() -> new ResourceNotFoundException("GeneralAssembly", "id", id));
        // Force-initialize the documents collection while the session is open
        entity.getDocuments().size();
        if (dto.getTitle() != null)
            entity.setTitle(dto.getTitle());
        if (dto.getMeetingYear() != null)
            entity.setMeetingYear(dto.getMeetingYear());
        if (dto.getMeetingDate() != null)
            entity.setMeetingDate(dto.getMeetingDate());
        if (dto.getStatus() != null)
            entity.setStatus(dto.getStatus());
        if (dto.getAssemblyType() != null)
            entity.setAssemblyType(dto.getAssemblyType());
        if (dto.getSummary() != null)
            entity.setSummary(dto.getSummary());
        if (dto.getDisplayOrder() != null)
            entity.setDisplayOrder(dto.getDisplayOrder());
        if (dto.getAgendaItems() != null) {
            entity.getAgendaItems().clear();
            for (int i = 0; i < dto.getAgendaItems().size(); i++) {
                final int order = i;
                entity.getAgendaItems().add(GeneralAssemblyAgendaItem.builder()
                        .assembly(entity).itemText(dto.getAgendaItems().get(i)).displayOrder(order).build());
            }
        }
        return toGeneralAssemblyDTO(generalAssemblyRepository.save(entity));
    }

    @Transactional
    @CacheEvict(value = "investorContent", allEntries = true)
    public void deleteGeneralAssembly(Long id) {
        GeneralAssembly entity = generalAssemblyRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("GeneralAssembly", "id", id));
        entity.setActive(false);
        generalAssemblyRepository.save(entity);
    }

    // ---- Assembly document management ----

    @Transactional
    @CacheEvict(value = "investorContent", allEntries = true)
    public GeneralAssemblyDocumentDTO addAssemblyDocument(Long assemblyId, GeneralAssemblyDocumentDTO dto) {
        GeneralAssembly assembly = generalAssemblyRepository.findById(assemblyId)
                .orElseThrow(() -> new ResourceNotFoundException("GeneralAssembly", "id", assemblyId));
        GeneralAssemblyDocument doc = GeneralAssemblyDocument.builder()
                .assembly(assembly)
                .assemblyYear(dto.getAssemblyYear() != null ? dto.getAssemblyYear() : assembly.getMeetingYear())
                .title(dto.getTitle())
                .documentUrl(dto.getDocumentUrl())
                .documentType(dto.getDocumentType() != null ? dto.getDocumentType() : "PDF")
                .fileSizeLabel(dto.getFileSizeLabel())
                .assemblyDate(dto.getAssemblyDate())
                .build();
        return toGeneralAssemblyDocumentDTO(generalAssemblyDocumentRepository.save(doc));
    }

    @Transactional
    @CacheEvict(value = "investorContent", allEntries = true)
    public void deleteAssemblyDocument(Long docId) {
        if (!generalAssemblyDocumentRepository.existsById(docId)) {
            throw new ResourceNotFoundException("GeneralAssemblyDocument", "id", docId);
        }
        generalAssemblyDocumentRepository.deleteById(docId);
    }

    // ---- File upload ----

    public String uploadAssemblyFile(MultipartFile file, Long assemblyId) {
        try {
            Path uploadPath = Paths.get(uploadDir, "assemblies", String.valueOf(assemblyId));
            Files.createDirectories(uploadPath);
            String filename = file.getOriginalFilename()
                    .replaceAll("[^a-zA-Z0-9._-]", "_");
            Path dest = uploadPath.resolve(filename);
            Files.copy(file.getInputStream(), dest, StandardCopyOption.REPLACE_EXISTING);
            return baseUrl + "/uploads/assemblies/" + assemblyId + "/" + filename;
        } catch (IOException e) {
            throw new RuntimeException("Failed to store file: " + e.getMessage(), e);
        }
    }

    public String uploadCommunicationFile(MultipartFile file, Long commId) {
        try {
            Path uploadPath = Paths.get(uploadDir, "communications", String.valueOf(commId));
            Files.createDirectories(uploadPath);
            String filename = file.getOriginalFilename()
                    .replaceAll("[^a-zA-Z0-9._-]", "_");
            Path dest = uploadPath.resolve(filename);
            Files.copy(file.getInputStream(), dest, StandardCopyOption.REPLACE_EXISTING);
            return baseUrl + "/uploads/communications/" + commId + "/" + filename;
        } catch (IOException e) {
            throw new RuntimeException("Failed to store communication file: " + e.getMessage(), e);
        }
    }

    @Transactional(readOnly = true)
    @Cacheable(value = "investorContent", key = "'shareholderStructure'")
    public List<ShareholderStructureDTO> getShareholderStructure() {
        return shareholderStructureRepository.findAllByActiveTrueOrderByDisplayOrderAsc()
                .stream().map(this::toShareholderStructureDTO).collect(Collectors.toList());
    }

    @CacheEvict(value = "investorContent", allEntries = true)
    public ShareholderStructureDTO updateShareholderStructure(Long id, ShareholderStructureDTO dto) {
        ShareholderStructure e = shareholderStructureRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("ShareholderStructure", "id", id));
        if (dto.getShareholderName() != null)
            e.setShareholderName(dto.getShareholderName());
        if (dto.getSharesLabel() != null)
            e.setSharesLabel(dto.getSharesLabel());
        if (dto.getPercentage() != null)
            e.setPercentage(dto.getPercentage());
        if (dto.getDisplayColor() != null)
            e.setDisplayColor(dto.getDisplayColor());
        if (dto.getDisplayOrder() != null)
            e.setDisplayOrder(dto.getDisplayOrder());
        return toShareholderStructureDTO(shareholderStructureRepository.save(e));
    }

    // ---- Investor Relations ----
    @Transactional(readOnly = true)
    @Cacheable(value = "investorContent", key = "'investorRelations'")
    public List<InvestorRelationsDTO> getInvestorRelations() {
        return investorRelationsRepository.findAll().stream().map(this::toInvestorRelationsDTO)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    @Cacheable(value = "investorContent", key = "'investorRelations:' + #id")
    public InvestorRelationsDTO getInvestorRelationsById(Long id) {
        return investorRelationsRepository.findById(id)
                .map(this::toInvestorRelationsDTO)
                .orElseThrow(() -> new ResourceNotFoundException("InvestorRelations", "id", id));
    }

    // ---- External auditors ----
    @Transactional(readOnly = true)
    @Cacheable(value = "investorContent", key = "'externalAuditors'")
    public List<ExternalAuditorDTO> getExternalAuditors() {
        return externalAuditorRepository.findAllByOrderByPeriodFromDesc()
                .stream().map(this::toExternalAuditorDTO).collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    @Cacheable(value = "investorContent", key = "'externalAuditor:' + #id")
    public ExternalAuditorDTO getExternalAuditorById(Long id) {
        return externalAuditorRepository.findById(id)
                .map(this::toExternalAuditorDTO)
                .orElseThrow(() -> new ResourceNotFoundException("ExternalAuditor", "id", id));
    }

    @Transactional(readOnly = true)
    @Cacheable(value = "investorContent", key = "'externalAuditorCurrent'")
    public ExternalAuditorDTO getCurrentExternalAuditor() {
        return externalAuditorRepository.findFirstByCurrentTrue()
                .map(this::toExternalAuditorDTO)
                .orElse(null);
    }

    /**
     * Evict all investor content cache entries (e.g. after admin updates static
     * content).
     */
    @CacheEvict(value = "investorContent", allEntries = true)
    public void evictInvestorContentCache() {
    }

    // ---- Organogram (JSON file-based) ----

    /**
     * Returns the full organogram hierarchy loaded from organograma.json in the
     * classpath.
     * To update the organogram, edit src/main/resources/organograma.json and
     * redeploy
     * (or call POST /api/v1/investor-content/cache/evict to refresh cache without
     * redeploy).
     */
    @Cacheable(value = "investorContent", key = "'organogram'")
    public OrganigramDTO getOrganogram() {
        return readJson("organograma.json", OrganigramDTO.class);
    }

    /**
     * Saves the full organogram hierarchy back to organograma.json on the
     * classpath.
     * Also evicts the cached version so subsequent GET calls return fresh data.
     */
    @CacheEvict(value = "investorContent", key = "'organogram'")
    public OrganigramDTO saveOrganogram(OrganigramDTO dto) {
        try {
            // Update meta timestamp
            if (dto.getMeta() != null) {
                dto.getMeta().setUpdatedAt(java.time.LocalDate.now().toString());
            }
            writeJson("organograma.json", dto);
            return dto;
        } catch (Exception e) {
            throw new RuntimeException("Failed to save organograma.json", e);
        }
    }

    // ---- Calendário de Divulgações (JSON file-based) ----

    @Cacheable(value = "investorContent", key = "'calendarioDivulgacoes'")
    public CalendarioDivulgacoesDTO getCalendarioDivulgacoes() {
        return readJson("calendario_divulgacoes.json", CalendarioDivulgacoesDTO.class);
    }

    @CacheEvict(value = "investorContent", key = "'calendarioDivulgacoes'")
    public CalendarioDivulgacoesDTO saveCalendarioDivulgacoes(CalendarioDivulgacoesDTO dto) {
        try {
            dto.setUpdatedAt(java.time.LocalDate.now().toString());
            writeJson("calendario_divulgacoes.json", dto);
            return dto;
        } catch (Exception e) {
            throw new RuntimeException("Failed to save calendario_divulgacoes.json", e);
        }
    }

    // ---- Estatutos Sociais (JSON file-based) ----

    @Cacheable(value = "investorContent", key = "'estatutos'")
    public EstatutosDTO getEstatutos() {
        return readJson("estatutos.json", EstatutosDTO.class);
    }

    @CacheEvict(value = "investorContent", key = "'estatutos'")
    public EstatutosDTO saveEstatutos(EstatutosDTO dto) {
        try {
            dto.setUpdatedAt(java.time.LocalDate.now().toString());
            writeJson("estatutos.json", dto);
            return dto;
        } catch (Exception e) {
            throw new RuntimeException("Failed to save estatutos.json", e);
        }
    }

    // ---- Annual Report Destaque (JSON file-based) ----

    @Cacheable(value = "investorContent", key = "'annualReportDestaque'")
    public AnnualReportDestaqueDTO getAnnualReportDestaque() {
        return readJson("annual_report_destaque.json", AnnualReportDestaqueDTO.class);
    }

    @CacheEvict(value = "investorContent", key = "'annualReportDestaque'")
    public AnnualReportDestaqueDTO saveAnnualReportDestaque(AnnualReportDestaqueDTO dto) {
        try {
            dto.setUpdatedAt(java.time.LocalDate.now().toString());
            writeJson("annual_report_destaque.json", dto);
            return dto;
        } catch (Exception e) {
            throw new RuntimeException("Failed to save annual_report_destaque.json", e);
        }
    }

    // ---- Investor FAQ (JSON file-based) ----

    @Cacheable(value = "investorContent", key = "'investorFaq'")
    public InvestorFaqDTO getInvestorFaq() {
        return readJson("investor_faq.json", InvestorFaqDTO.class);
    }

    @CacheEvict(value = "investorContent", key = "'investorFaq'")
    public InvestorFaqDTO saveInvestorFaq(InvestorFaqDTO dto) {
        try {
            dto.setUpdatedAt(java.time.LocalDate.now().toString());
            writeJson("investor_faq.json", dto);
            return dto;
        } catch (Exception e) {
            throw new RuntimeException("Failed to save investor_faq.json", e);
        }
    }

    // ---- Órgãos Sociais Members (JSON file-based) ----

    @Cacheable(value = "investorContent", key = "'organMembers'")
    public OrganMembersDTO getOrganMembers() {
        return readJson("organ_members.json", OrganMembersDTO.class);
    }

    @CacheEvict(value = "investorContent", key = "'organMembers'")
    public OrganMembersDTO saveOrganMembers(OrganMembersDTO dto) {
        try {
            dto.setUpdatedAt(java.time.LocalDate.now().toString());
            writeJson("organ_members.json", dto);
            return dto;
        } catch (Exception e) {
            throw new RuntimeException("Failed to save organ_members.json", e);
        }
    }

    // ---- Carousel Slides (JSON file-based) ----

    @Cacheable(value = "investorContent", key = "'carouselSlides'")
    public CarouselSlidesDTO getCarouselSlides() {
        return readJson("carousel_slides.json", CarouselSlidesDTO.class);
    }

    @CacheEvict(value = "investorContent", key = "'carouselSlides'")
    public String uploadCarouselSlideImage(String slideId, MultipartFile file) {
        try {
            String original = file.getOriginalFilename() != null ? file.getOriginalFilename() : "image";
            String filename = original.replaceAll("[^a-zA-Z0-9._-]", "_");
            Path uploadPath = Paths.get(uploadDir, "carousel-slides", slideId);
            Files.createDirectories(uploadPath);
            Files.copy(file.getInputStream(), uploadPath.resolve(filename), StandardCopyOption.REPLACE_EXISTING);
            String url = baseUrl + "/uploads/carousel-slides/" + slideId + "/" + filename;

            CarouselSlidesDTO current = getCarouselSlides();
            if (current.getSlides() != null) {
                current.getSlides().stream()
                        .filter(slide -> slideId.equals(slide.getId()))
                        .findFirst()
                        .ifPresent(slide -> slide.setImageUrl(url));
            }
            saveCarouselSlides(current);

            return url;
        } catch (IOException e) {
            throw new RuntimeException("Failed to upload carousel slide image", e);
        }
    }

    @CacheEvict(value = "investorContent", key = "'carouselSlides'")
    public CarouselSlidesDTO saveCarouselSlides(CarouselSlidesDTO dto) {
        try {
            dto.setUpdatedAt(java.time.LocalDate.now().toString());
            writeJson("carousel_slides.json", dto);
            return dto;
        } catch (Exception e) {
            throw new RuntimeException("Failed to save carousel_slides.json", e);
        }
    }

    // ---- Sobre Nós Carousel Slides (JSON file-based) ----

    @Cacheable(value = "investorContent", key = "'sobreNosCarouselSlides'")
    public CarouselSlidesDTO getSobreNosCarouselSlides() {
        return readJson("sobre_nos_carousel_slides.json", CarouselSlidesDTO.class);
    }

    @CacheEvict(value = "investorContent", key = "'sobreNosCarouselSlides'")
    public String uploadSobreNosCarouselSlideImage(String slideId, MultipartFile file) {
        try {
            String original = file.getOriginalFilename() != null ? file.getOriginalFilename() : "image";
            String filename = original.replaceAll("[^a-zA-Z0-9._-]", "_");
            Path uploadPath = Paths.get(uploadDir, "sobre-nos-carousel-slides", slideId);
            Files.createDirectories(uploadPath);
            Files.copy(file.getInputStream(), uploadPath.resolve(filename), StandardCopyOption.REPLACE_EXISTING);
            String url = baseUrl + "/uploads/sobre-nos-carousel-slides/" + slideId + "/" + filename;

            CarouselSlidesDTO current = getSobreNosCarouselSlides();
            if (current.getSlides() != null) {
                current.getSlides().stream()
                        .filter(slide -> slideId.equals(slide.getId()))
                        .findFirst()
                        .ifPresent(slide -> slide.setImageUrl(url));
            }
            saveSobreNosCarouselSlides(current);

            return url;
        } catch (IOException e) {
            throw new RuntimeException("Failed to upload sobre-nos carousel slide image", e);
        }
    }

    @CacheEvict(value = "investorContent", key = "'sobreNosCarouselSlides'")
    public CarouselSlidesDTO saveSobreNosCarouselSlides(CarouselSlidesDTO dto) {
        try {
            dto.setUpdatedAt(java.time.LocalDate.now().toString());
            writeJson("sobre_nos_carousel_slides.json", dto);
            return dto;
        } catch (Exception e) {
            throw new RuntimeException("Failed to save sobre_nos_carousel_slides.json", e);
        }
    }

    // ---- Card Visuals (JSON file-based) ----

    @Cacheable(value = "investorContent", key = "'cardVisuals'")
    public CardVisualsDTO getCardVisuals() {
        return readJson("card_visuals.json", CardVisualsDTO.class);
    }

    @CacheEvict(value = "investorContent", key = "'cardVisuals'")
    public CardVisualsDTO saveCardVisuals(CardVisualsDTO dto) {
        try {
            dto.setUpdatedAt(java.time.LocalDate.now().toString());
            writeJson("card_visuals.json", dto);
            return dto;
        } catch (Exception e) {
            throw new RuntimeException("Failed to save card_visuals.json", e);
        }
    }

    // ---- AG Platform submenu (JSON file-based) ----

    @Cacheable(value = "investorContent", key = "'agPlatform'")
    public AgPlatformDTO getAgPlatform() {
        return readJson("ag_platform.json", AgPlatformDTO.class);
    }

    @CacheEvict(value = "investorContent", key = "'agPlatform'")
    public AgPlatformDTO saveAgPlatform(AgPlatformDTO dto) {
        try {
            dto.setUpdatedAt(java.time.LocalDate.now().toString());
            writeJson("ag_platform.json", dto);
            return dto;
        } catch (Exception e) {
            throw new RuntimeException("Failed to save ag_platform.json", e);
        }
    }

    // ---- Who We Are (JSON file-based) ----

    @Cacheable(value = "investorContent", key = "'aboutWhoWeAre'")
    public WhoWeAreContentDTO getWhoWeAreContent() {
        return readJson("who_we_are.json", WhoWeAreContentDTO.class);
    }

    @CacheEvict(value = "investorContent", key = "'aboutWhoWeAre'")
    public WhoWeAreContentDTO saveWhoWeAreContent(WhoWeAreContentDTO dto) {
        try {
            dto.setRoute("/ensa/quem-somos");
            dto.setUpdatedAt(java.time.LocalDate.now().toString());

            writeJson("who_we_are.json", dto);
            return dto;
        } catch (Exception e) {
            throw new RuntimeException("Failed to save who_we_are.json", e);
        }
    }

    // ---- Participadas (JSON file-based) ----

    @Cacheable(value = "investorContent", key = "'participadas'")
    public ParticipadasDataDTO getParticipadas() {
        return readJson("participadas.json", ParticipadasDataDTO.class);
    }

    @CacheEvict(value = "investorContent", key = "'participadas'")
    public ParticipadasDataDTO saveParticipadas(ParticipadasDataDTO dto) {
        try {
            dto.setUpdatedAt(java.time.LocalDate.now().toString());
            writeJson("participadas.json", dto);
            return dto;
        } catch (Exception e) {
            throw new RuntimeException("Failed to save participadas.json", e);
        }
    }

    // ---- Políticas / Legislação (JSON file-based) ----

    @Cacheable(value = "investorContent", key = "'politicasPage'")
    public PolicyLegislationPageDTO getPoliticasPage() {
        return readJson("politicas_page.json", PolicyLegislationPageDTO.class);
    }

    @CacheEvict(value = "investorContent", key = "'politicasPage'")
    public PolicyLegislationPageDTO savePoliticasPage(PolicyLegislationPageDTO dto) {
        try {
            dto.setRoute("/politicas");
            dto.setUpdatedAt(java.time.LocalDate.now().toString());
            writeJson("politicas_page.json", dto);
            return dto;
        } catch (Exception e) {
            throw new RuntimeException("Failed to save politicas_page.json", e);
        }
    }

    @Cacheable(value = "investorContent", key = "'legislacaoPage'")
    public PolicyLegislationPageDTO getLegislacaoPage() {
        return readJson("legislacao_page.json", PolicyLegislationPageDTO.class);
    }

    @CacheEvict(value = "investorContent", key = "'legislacaoPage'")
    public PolicyLegislationPageDTO saveLegislacaoPage(PolicyLegislationPageDTO dto) {
        try {
            dto.setRoute("/legislacao");
            dto.setUpdatedAt(java.time.LocalDate.now().toString());
            writeJson("legislacao_page.json", dto);
            return dto;
        } catch (Exception e) {
            throw new RuntimeException("Failed to save legislacao_page.json", e);
        }
    }

    // ---- Governance Políticas (new CT format) ----

    @Cacheable(value = "investorContent", key = "'governancePoliticas'")
    public GovernancePoliticasDTO getGovernancePoliticas() {
        return readJson("governance_politicas.json", GovernancePoliticasDTO.class);
    }

    @CacheEvict(value = "investorContent", key = "'governancePoliticas'")
    public GovernancePoliticasDTO saveGovernancePoliticas(GovernancePoliticasDTO dto) {
        try {
            dto.setUpdatedAt(java.time.LocalDate.now().toString());
            writeJson("governance_politicas.json", dto);
            return dto;
        } catch (Exception e) {
            throw new RuntimeException("Failed to save governance_politicas.json", e);
        }
    }

    // ---- Governance Legislação (new CT format) ----

    @Cacheable(value = "investorContent", key = "'governanceLegislacao'")
    public GovernanceLegislacaoDTO getGovernanceLegislacao() {
        return readJson("governance_legislacao.json", GovernanceLegislacaoDTO.class);
    }

    @CacheEvict(value = "investorContent", key = "'governanceLegislacao'")
    public GovernanceLegislacaoDTO saveGovernanceLegislacao(GovernanceLegislacaoDTO dto) {
        try {
            dto.setUpdatedAt(java.time.LocalDate.now().toString());
            writeJson("governance_legislacao.json", dto);
            return dto;
        } catch (Exception e) {
            throw new RuntimeException("Failed to save governance_legislacao.json", e);
        }
    }

    @Cacheable(value = "investorContent", key = "'financialIndicatorsPage'")
    public FinancialIndicatorsPageDTO getFinancialIndicatorsPage() {
        return readJson("financial_indicators.json", FinancialIndicatorsPageDTO.class);
    }

    @CacheEvict(value = "investorContent", key = "'financialIndicatorsPage'")
    public FinancialIndicatorsPageDTO saveFinancialIndicatorsPage(FinancialIndicatorsPageDTO dto) {
        try {
            dto.setRoute("/ensa/indicadores-financeiros");
            dto.setUpdatedAt(java.time.LocalDate.now().toString());

            writeJson("financial_indicators.json", dto);
            return dto;
        } catch (Exception e) {
            throw new RuntimeException("Failed to save financial_indicators.json", e);
        }
    }

    // ---- Financial Dashboard (/dashboard-financeiro) ----

    @Cacheable(value = "investorContent", key = "'financialDashboard'")
    public FinancialDashboardDTO getFinancialDashboard() {
        FinancialDashboardDTO dto = readJson("financial_dashboard.json", FinancialDashboardDTO.class);
        if (dto == null) {
            dto = FinancialDashboardDTO.builder()
                    .headerTitle("Performance Financeira Interactiva")
                    .headerDescription(
                            "Acompanhe semanalmente a evolução dos principais indicadores de performance (KPIs) e rácios estratégicos da ENSA Seguros.")
                    .powerBiUrl("https://app.powerbi.com/view?r=eyJrIjoiODZkZTcyYm")
                    .chartTitle("Evolução de Prémios e Sinistralidade")
                    .kpis(java.util.List.of(
                            FinancialDashboardDTO.KpiCardDTO.builder().label("Prémios Brutos Emitidos")
                                    .value("473,1 mM").suffix("AOA").growth("+12.5%").isNegativeGood(false)
                                    .color("#164993").build(),
                            FinancialDashboardDTO.KpiCardDTO.builder().label("Lucro Líquido do Exercício")
                                    .value("18,4 mM").suffix("AOA").growth("+8.2%").isNegativeGood(false)
                                    .color("#10b981").build(),
                            FinancialDashboardDTO.KpiCardDTO.builder().label("Rácio Combinado").value("94.2%")
                                    .suffix("").growth("-2.1%").isNegativeGood(true).color("#e63c2e").build(),
                            FinancialDashboardDTO.KpiCardDTO.builder().label("Rácio de Solvência").value("185%")
                                    .suffix("").growth("+5.4%").isNegativeGood(false).color("#6366f1").build()))
                    .chartData(java.util.List.of(
                            FinancialDashboardDTO.ChartRowDTO.builder().year("2019").premiums(210.0).claims(145.0)
                                    .profit(12.0).build(),
                            FinancialDashboardDTO.ChartRowDTO.builder().year("2020").premiums(245.0).claims(160.0)
                                    .profit(14.0).build(),
                            FinancialDashboardDTO.ChartRowDTO.builder().year("2021").premiums(278.0).claims(185.0)
                                    .profit(15.0).build(),
                            FinancialDashboardDTO.ChartRowDTO.builder().year("2022").premiums(312.0).claims(198.0)
                                    .profit(17.0).build(),
                            FinancialDashboardDTO.ChartRowDTO.builder().year("2023").premiums(379.0).claims(235.0)
                                    .profit(18.0).build(),
                            FinancialDashboardDTO.ChartRowDTO.builder().year("2024").premiums(473.0).claims(282.0)
                                    .profit(21.0).build()))
                    .segments(java.util.List.of(
                            FinancialDashboardDTO.SegmentDTO.builder().name("Não-Vida").value(72.0).color("#164993")
                                    .build(),
                            FinancialDashboardDTO.SegmentDTO.builder().name("Vida").value(28.0).color("#e63c2e")
                                    .build()))
                    .marketShareNote("Liderança consolidada com 37% de quota de mercado GERAL em Angola.")
                    .build();
        }
        return dto;
    }

    @CacheEvict(value = "investorContent", key = "'financialDashboard'")
    public FinancialDashboardDTO saveFinancialDashboard(FinancialDashboardDTO dto) {
        try {
            writeJson("financial_dashboard.json", dto);
            return dto;
        } catch (Exception e) {
            throw new RuntimeException("Failed to save financial_dashboard.json", e);
        }
    }

    @Cacheable(value = "investorContent", key = "'macroIndicators'")
    public MacroIndicatorsDTO getMacroIndicators() {
        MacroIndicatorsDTO dto = readJson("macro_indicators.json", MacroIndicatorsDTO.class);
        if (dto == null) {
            dto = MacroIndicatorsDTO.builder()
                    .eyebrow("ECONOMIA")
                    .title("Indicadores Macroeconómicos")
                    .subtitle("Principais indicadores macroeconómicos de Angola relevantes para o contexto de investimento.")
                    .source("Fonte: BNA / INE")
                    .indicators(java.util.List.of(
                            MacroIndicatorsDTO.MacroIndicatorItemDTO.builder().id("pib")
                                    .label("Produto Interno Bruto (PIB)").value("4,1").unit("%").change("+0.7 p.p.")
                                    .trend("up").period("2024").iconKey("pib").accentColor("#164993").active(true).build(),
                            MacroIndicatorsDTO.MacroIndicatorItemDTO.builder().id("inflacao")
                                    .label("Taxa de Inflação").value("22,3").unit("%").change("-1.4 p.p.")
                                    .trend("down").period("2024").iconKey("inflacao").accentColor("#e63c2e").active(true).build(),
                            MacroIndicatorsDTO.MacroIndicatorItemDTO.builder().id("juro")
                                    .label("Taxa de Juro (BNA)").value("19,50").unit("%").change("0.00 p.p.")
                                    .trend("neutral").period("2024").iconKey("juro").accentColor("#6366f1").active(true).build(),
                            MacroIndicatorsDTO.MacroIndicatorItemDTO.builder().id("cambio")
                                    .label("Taxa de Câmbio (USD/AOA)").value("828,45").unit("AOA").change("+0.45%")
                                    .trend("up").period("2024").iconKey("cambio").accentColor("#10b981").active(true).build()))
                    .build();
        }
        return dto;
    }

    @CacheEvict(value = "investorContent", key = "'macroIndicators'")
    public MacroIndicatorsDTO saveMacroIndicators(MacroIndicatorsDTO dto) {
        try {
            dto.setUpdatedAt(java.time.LocalDate.now().toString());
            writeJson("macro_indicators.json", dto);
            return dto;
        } catch (Exception e) {
            throw new RuntimeException("Failed to save macro_indicators.json", e);
        }
    }

    @Cacheable(value = "investorContent", key = "'ceoMessage'")
    public CeoMessageDTO getCeoMessage() {
        return readJson("ceo_message.json", CeoMessageDTO.class);
    }

    @CacheEvict(value = "investorContent", key = "'ceoMessage'")
    public CeoMessageDTO saveCeoMessage(CeoMessageDTO dto) {
        try {
            dto.setUpdatedAt(java.time.LocalDate.now().toString());
            writeJson("ceo_message.json", dto);
            return dto;
        } catch (Exception e) {
            throw new RuntimeException("Failed to save ceo_message.json", e);
        }
    }

    @CacheEvict(value = "investorContent", key = "'ceoMessage'")
    public String uploadCeoPhoto(MultipartFile file) {
        try {
            String original = file.getOriginalFilename() != null ? file.getOriginalFilename() : "photo";
            String filename = original.replaceAll("[^a-zA-Z0-9._-]", "_");
            Path uploadPath = Paths.get(uploadDir, "ceo-message");
            Files.createDirectories(uploadPath);
            Files.copy(file.getInputStream(), uploadPath.resolve(filename), StandardCopyOption.REPLACE_EXISTING);
            String url = baseUrl + "/uploads/ceo-message/" + filename;
            // Patch the JSON's photoUrl immediately
            CeoMessageDTO current = getCeoMessage();
            current.setPhotoUrl(url);
            saveCeoMessage(current);
            return url;
        } catch (IOException e) {
            throw new RuntimeException("Failed to upload CEO photo", e);
        }
    }

    // ---- Plano Estratégico ----
    @Cacheable(value = "investorContent", key = "'planoEstrategico'")
    public PlanoEstrategicoDTO getPlanoEstrategico() {
        return readJson("plano_estrategico.json", PlanoEstrategicoDTO.class);
    }

    @CacheEvict(value = "investorContent", key = "'planoEstrategico'")
    public PlanoEstrategicoDTO savePlanoEstrategico(PlanoEstrategicoDTO dto) {
        try {
            writeJson("plano_estrategico.json", dto);
            return dto;
        } catch (Exception e) {
            throw new RuntimeException("Failed to save plano_estrategico.json", e);
        }
    }

    // ---- Mappers ----
    private HistoricalMilestoneDTO toMilestoneDTO(HistoricalMilestone e) {
        return HistoricalMilestoneDTO.builder()
                .id(e.getId()).title(e.getTitle()).description(e.getDescription())
                .milestoneYear(e.getMilestoneYear()).displayOrder(e.getDisplayOrder())
                .imageUrl(e.getImageUrl()).contentHtml(e.getContentHtml()).eventTitle(e.getEventTitle())
                .createdAt(e.getCreatedAt()).build();
    }

    private BoardMemberDTO toBoardMemberDTO(BoardMember e) {
        return BoardMemberDTO.builder()
                .id(e.getId()).fullName(e.getFullName()).role(e.getRole()).bio(e.getBio())
                .cvDocumentUrl(e.getCvDocumentUrl()).photoUrl(e.getPhotoUrl()).displayOrder(e.getDisplayOrder())
                .createdAt(e.getCreatedAt()).build();
    }

    private CorporateGovernanceReportDTO toGovernanceReportDTO(CorporateGovernanceReport e) {
        return CorporateGovernanceReportDTO.builder()
                .id(e.getId()).title(e.getTitle()).documentUrl(e.getDocumentUrl()).reportYear(e.getReportYear())
                .language(e.getLanguage()).createdAt(e.getCreatedAt()).build();
    }

    private FinancialStatementDTO toFinancialStatementDTO(FinancialStatement e) {
        return FinancialStatementDTO.builder()
                .id(e.getId()).year(e.getYear()).title(e.getTitle()).documentUrl(e.getDocumentUrl())
                .statementType(e.getStatementType()).language(e.getLanguage()).createdAt(e.getCreatedAt()).build();
    }

    private BusinessIndicatorDTO toBusinessIndicatorDTO(BusinessIndicator e) {
        return BusinessIndicatorDTO.builder()
                .id(e.getId()).title(e.getTitle()).indicatorValue(e.getIndicatorValue())
                .numericValue(e.getNumericValue())
                .periodYear(e.getPeriodYear()).periodQuarter(e.getPeriodQuarter()).category(e.getCategory())
                .unit(e.getUnit()).createdAt(e.getCreatedAt()).build();
    }

    private CommunicationDTO toCommunicationDTO(Communication e) {
        return CommunicationDTO.builder()
                .id(e.getId()).title(e.getTitle()).communicationType(e.getCommunicationType()).summary(e.getSummary())
                .documentUrl(e.getDocumentUrl()).publishedAt(e.getPublishedAt())
                .slugId(e.getSlugId()).category(e.getCategory()).contentHtml(e.getContentHtml())
                .imageUrl(e.getImageUrl()).author(e.getAuthor())
                .displaySections(e.getDisplaySections())
                .createdAt(e.getCreatedAt()).build();
    }

    private EventDTO toEventDTO(Event e) {
        return EventDTO.builder()
                .id(e.getId()).title(e.getTitle()).description(e.getDescription()).eventDate(e.getEventDate())
                .endDate(e.getEndDate())
                .location(e.getLocation()).eventType(e.getEventType()).createdAt(e.getCreatedAt()).build();
    }

    private SubsidiaryDTO toSubsidiaryDTO(Subsidiary e) {
        return SubsidiaryDTO.builder()
                .id(e.getId()).entityName(e.getEntityName()).description(e.getDescription())
                .participationPercentage(e.getParticipationPercentage())
                .country(e.getCountry()).websiteUrl(e.getWebsiteUrl()).createdAt(e.getCreatedAt()).build();
    }

    private GeneralAssemblyDocumentDTO toGeneralAssemblyDocumentDTO(GeneralAssemblyDocument e) {
        return GeneralAssemblyDocumentDTO.builder()
                .id(e.getId()).assemblyYear(e.getAssemblyYear()).title(e.getTitle()).documentUrl(e.getDocumentUrl())
                .assemblyDate(e.getAssemblyDate()).documentType(e.getDocumentType())
                .assemblyId(e.getAssembly() != null ? e.getAssembly().getId() : null)
                .fileSizeLabel(e.getFileSizeLabel())
                .createdAt(e.getCreatedAt()).build();
    }

    private GeneralAssemblyDTO toGeneralAssemblyDTO(GeneralAssembly e) {
        List<String> agenda = e.getAgendaItems().stream()
                .map(GeneralAssemblyAgendaItem::getItemText).collect(Collectors.toList());
        List<GeneralAssemblyDocumentDTO> docs = e.getDocuments().stream()
                .map(this::toGeneralAssemblyDocumentDTO).collect(Collectors.toList());
        return GeneralAssemblyDTO.builder()
                .id(e.getId()).slugId(e.getSlugId()).title(e.getTitle())
                .meetingYear(e.getMeetingYear()).meetingDate(e.getMeetingDate())
                .status(e.getStatus()).assemblyType(e.getAssemblyType()).summary(e.getSummary())
                .displayOrder(e.getDisplayOrder()).agendaItems(agenda).documents(docs).build();
    }

    private ShareholderStructureDTO toShareholderStructureDTO(ShareholderStructure e) {
        return ShareholderStructureDTO.builder()
                .id(e.getId()).shareholderName(e.getShareholderName()).sharesLabel(e.getSharesLabel())
                .percentage(e.getPercentage()).displayColor(e.getDisplayColor()).displayOrder(e.getDisplayOrder())
                .build();
    }

    private InvestorRelationsDTO toInvestorRelationsDTO(InvestorRelations e) {
        return InvestorRelationsDTO.builder()
                .id(e.getId()).email(e.getEmail()).phone(e.getPhone()).address(e.getAddress())
                .otherContacts(e.getOtherContacts()).updatedAt(e.getUpdatedAt()).build();
    }

    private ExternalAuditorDTO toExternalAuditorDTO(ExternalAuditor e) {
        return ExternalAuditorDTO.builder()
                .id(e.getId()).auditorName(e.getAuditorName()).contactInfo(e.getContactInfo())
                .periodFrom(e.getPeriodFrom()).periodTo(e.getPeriodTo()).current(e.isCurrent())
                .updatedAt(e.getUpdatedAt()).build();
    }

    // ---- Newsletters ----
    @Transactional(readOnly = true)
    @Cacheable(value = "investorContent", key = "'newsletters'")
    public List<NewsletterDTO> getNewsletters() {
        return newsletterRepository.findAllByIsPublishedTrueOrderByYearDescPublicationDateDesc()
                .stream().map(this::toNewsletterDTO).collect(Collectors.toList());
    }

    public List<NewsletterDTO> getAllNewsletters() {
        return newsletterRepository.findAllByOrderByYearDescPublicationDateDesc()
                .stream().map(this::toNewsletterDTO).collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    @Cacheable(value = "investorContent", key = "'newsletter:' + #id")
    public NewsletterDTO getNewsletterById(Long id) {
        return newsletterRepository.findById(id)
                .map(this::toNewsletterDTO)
                .orElseThrow(() -> new ResourceNotFoundException("Newsletter", "id", id));
    }

    @Transactional
    @CacheEvict(value = "investorContent", allEntries = true)
    public NewsletterDTO createNewsletter(NewsletterDTO dto) {
        Newsletter entity = Newsletter.builder()
                .title(dto.getTitle())
                .description(dto.getDescription())
                .edition(dto.getEdition())
                .publicationDate(dto.getPublicationDate())
                .documentUrl(dto.getDocumentUrl() != null ? dto.getDocumentUrl() : "#")
                .coverImageUrl(dto.getCoverImageUrl())
                .year(dto.getYear() != null ? dto.getYear() : java.time.LocalDate.now().getYear())
                .isPublished(dto.getIsPublished() != null ? dto.getIsPublished() : true)
                .build();
        return toNewsletterDTO(newsletterRepository.save(entity));
    }

    @Transactional
    @CacheEvict(value = "investorContent", allEntries = true)
    public NewsletterDTO updateNewsletter(Long id, NewsletterDTO dto) {
        Newsletter entity = newsletterRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Newsletter", "id", id));
        if (dto.getTitle() != null && !dto.getTitle().isBlank()) entity.setTitle(dto.getTitle());
        if (dto.getDescription() != null) entity.setDescription(dto.getDescription());
        if (dto.getEdition() != null) entity.setEdition(dto.getEdition());
        if (dto.getPublicationDate() != null) entity.setPublicationDate(dto.getPublicationDate());
        if (dto.getDocumentUrl() != null && !dto.getDocumentUrl().isBlank()) entity.setDocumentUrl(dto.getDocumentUrl());
        if (dto.getCoverImageUrl() != null) entity.setCoverImageUrl(dto.getCoverImageUrl());
        if (dto.getYear() != null) entity.setYear(dto.getYear());
        if (dto.getIsPublished() != null) entity.setIsPublished(dto.getIsPublished());
        return toNewsletterDTO(newsletterRepository.save(entity));
    }

    @Transactional
    @CacheEvict(value = "investorContent", allEntries = true)
    public void deleteNewsletter(Long id) {
        newsletterRepository.deleteById(id);
    }

    public String uploadNewsletterFile(MultipartFile file, Long id) {
        try {
            Path uploadPath = Paths.get(uploadDir, "newsletters", String.valueOf(id));
            Files.createDirectories(uploadPath);
            String originalName = file.getOriginalFilename();
            String filename = (originalName != null ? originalName : "newsletter").replaceAll("[^a-zA-Z0-9._-]", "_");
            Files.copy(file.getInputStream(), uploadPath.resolve(filename), StandardCopyOption.REPLACE_EXISTING);
            return baseUrl + "/uploads/newsletters/" + id + "/" + filename;
        } catch (IOException e) {
            throw new RuntimeException("Failed to store file: " + e.getMessage(), e);
        }
    }

    private NewsletterDTO toNewsletterDTO(Newsletter e) {
        return NewsletterDTO.builder()
                .id(e.getId())
                .title(e.getTitle())
                .description(e.getDescription())
                .edition(e.getEdition())
                .publicationDate(e.getPublicationDate())
                .documentUrl(e.getDocumentUrl())
                .coverImageUrl(e.getCoverImageUrl())
                .year(e.getYear())
                .isPublished(e.getIsPublished())
                .createdAt(e.getCreatedAt())
                .build();
    }
}
