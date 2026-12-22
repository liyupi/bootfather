package com.bootfather.core.infra.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.bootfather.core.framework.api.PageQuery;
import com.bootfather.core.framework.api.PageResult;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.persistence.AfterCommitExecutor;
import com.bootfather.core.infra.config.ObjectStorageProperties;
import com.bootfather.core.infra.domain.InfraFileRecordEntity;
import com.bootfather.core.infra.mapper.InfraFileRecordMapper;
import com.bootfather.core.infra.storage.ObjectStorageProvider;
import java.io.IOException;
import java.io.InputStream;
import java.io.PushbackInputStream;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

/**
 * 文件流式上传、安全扩展名白名单校验、流式下载与在线预览服务（通过 {@link ObjectStorageProvider} 解耦本地与 S3 存储）。
 */
@Service
public class InfraFileService {

    private static final Logger log = LoggerFactory.getLogger(InfraFileService.class);
    private static final DateTimeFormatter DATE_DIR_FORMAT = DateTimeFormatter.ofPattern("yyyy/MM/dd");
    private static final int MAGIC_HEADER_LENGTH = 16;

    /** 默认允许上传的安全业务文件扩展名白名单（严格排除 .jsp/.php/.sh/.exe/.bat/.html/.svg 等高危 XSS/RCE 风险类型）。 */
    private static final Set<String> DEFAULT_ALLOWED_EXTENSIONS = Set.of(
            ".txt", ".md", ".csv", ".json", ".xml", ".yaml", ".yml",
            ".pdf", ".doc", ".docx", ".xls", ".xlsx", ".ppt", ".pptx",
            ".png", ".jpg", ".jpeg", ".gif", ".webp", ".bmp", ".ico",
            ".mp3", ".wav", ".mp4", ".webm",
            ".zip", ".tar", ".gz", ".7z", ".rar", ".bin"
    );

    /** 安全扩展名到标准 MIME 类型的静态权威映射表（彻底杜绝客户端伪造 multipart Content-Type）。 */
    private static final Map<String, String> SAFE_EXTENSION_MIME_MAP = Map.ofEntries(
            Map.entry(".txt", "text/plain"),
            Map.entry(".md", "text/markdown"),
            Map.entry(".csv", "text/csv"),
            Map.entry(".json", "application/json"),
            Map.entry(".xml", "application/xml"),
            Map.entry(".yaml", "application/yaml"),
            Map.entry(".yml", "application/yaml"),
            Map.entry(".pdf", "application/pdf"),
            Map.entry(".doc", "application/msword"),
            Map.entry(".docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
            Map.entry(".xls", "application/vnd.ms-excel"),
            Map.entry(".xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
            Map.entry(".ppt", "application/vnd.ms-powerpoint"),
            Map.entry(".pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation"),
            Map.entry(".png", "image/png"),
            Map.entry(".jpg", "image/jpeg"),
            Map.entry(".jpeg", "image/jpeg"),
            Map.entry(".gif", "image/gif"),
            Map.entry(".webp", "image/webp"),
            Map.entry(".bmp", "image/bmp"),
            Map.entry(".ico", "image/x-icon"),
            Map.entry(".mp3", "audio/mpeg"),
            Map.entry(".wav", "audio/wav"),
            Map.entry(".mp4", "video/mp4"),
            Map.entry(".webm", "video/webm"),
            Map.entry(".zip", "application/zip"),
            Map.entry(".tar", "application/x-tar"),
            Map.entry(".gz", "application/gzip"),
            Map.entry(".7z", "application/x-7z-compressed"),
            Map.entry(".rar", "application/vnd.rar"),
            Map.entry(".bin", MediaType.APPLICATION_OCTET_STREAM_VALUE)
    );

    /** 需校验文件头魔数的在线可预览二进制扩展名集合（防止伪装成图片/PDF 的 HTML/XSS 载荷）。 */
    private static final Set<String> MAGIC_VERIFIED_EXTENSIONS = Set.of(
            ".png", ".jpg", ".jpeg", ".gif", ".webp", ".pdf"
    );

    /** 默认显式阻断的高危脚本、可执行文件与存储型 XSS 文件扩展名。 */
    private static final Set<String> HIGH_RISK_EXTENSIONS = Set.of(
            ".jsp", ".jspx", ".php", ".phtml", ".asp", ".aspx",
            ".sh", ".bash", ".zsh", ".exe", ".dll", ".bat", ".cmd", ".ps1", ".vbs", ".msi",
            ".jar", ".war", ".class",
            ".html", ".htm", ".xhtml", ".svg", ".svgz", ".js", ".mjs", ".swf"
    );

    private final InfraFileRecordMapper fileRecordMapper;
    private final ObjectStorageProvider defaultStorageProvider;
    private final ObjectStorageProperties storageProperties;
    private final InfraStorageConfigService storageConfigService;

    /**
     * 单元测试便捷构造器。
     *
     * @param fileRecordMapper 文件元数据 Mapper
     * @param storageProvider  默认对象存储提供者
     */
    public InfraFileService(InfraFileRecordMapper fileRecordMapper, ObjectStorageProvider storageProvider) {
        this(fileRecordMapper, storageProvider, null, null);
    }

    /**
     * Spring 自动装配构造器，支持扩展名策略配置与数据库动态存储路由。
     *
     * @param fileRecordMapper            文件元数据 Mapper
     * @param defaultStorageProvider      默认对象存储提供者
     * @param storagePropertiesProvider   对象存储属性配置提供器
     * @param storageConfigServiceProvider 动态存储配置服务提供器
     */
    @Autowired
    public InfraFileService(
            InfraFileRecordMapper fileRecordMapper,
            ObjectStorageProvider defaultStorageProvider,
            ObjectProvider<ObjectStorageProperties> storagePropertiesProvider,
            ObjectProvider<InfraStorageConfigService> storageConfigServiceProvider) {
        this.fileRecordMapper = fileRecordMapper;
        this.defaultStorageProvider = defaultStorageProvider;
        this.storageProperties = storagePropertiesProvider != null
                ? storagePropertiesProvider.getIfAvailable(ObjectStorageProperties::new)
                : new ObjectStorageProperties();
        this.storageConfigService = storageConfigServiceProvider != null
                ? storageConfigServiceProvider.getIfAvailable() : null;
    }

    /**
     * 在安全扩展名白名单校验下以流式方式上传文件至当前激活存储并持久化元数据与 SHA-256 摘要。
     *
     * @param file 上传的 Multipart 文件
     * @return 文件记录摘要
     */
    @Transactional(rollbackFor = Exception.class)
    public FileRecordSummary upload(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "上传文件不能为空");
        }

        String originalName = sanitizeOriginalName(file.getOriginalFilename());
        String extension = validateAndExtractSafeExtension(originalName);
        String objectKey = "files/" + LocalDate.now().format(DATE_DIR_FORMAT) + "/"
                + UUID.randomUUID().toString().replace("-", "") + extension;

        ActiveUploadTarget target = resolveActiveUploadTarget();
        ObjectStorageProvider provider = target.provider();
        String contentType;
        String sha256;
        long size = file.getSize();
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (InputStream rawIn = file.getInputStream();
                 PushbackInputStream pushbackIn = new PushbackInputStream(rawIn, MAGIC_HEADER_LENGTH)) {
                byte[] headerBuf = new byte[MAGIC_HEADER_LENGTH];
                int read = readHeaderBytes(pushbackIn, headerBuf);
                if (read > 0) {
                    pushbackIn.unread(headerBuf, 0, read);
                }
                byte[] magicHeader = read > 0 ? Arrays.copyOf(headerBuf, read) : new byte[0];
                // 严格依据白名单扩展名 + 文件头魔数推导 MIME，绝不采信客户端上传的 multipart Content-Type
                contentType = resolveAccurateContentType(originalName, magicHeader);
                try (DigestInputStream digestIn = new DigestInputStream(pushbackIn, md)) {
                    provider.putObject(objectKey, digestIn, contentType, size);
                }
            }
            sha256 = HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("JVM 缺少 SHA-256 算法实现", ex);
        } catch (IOException ex) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "读取上传文件流失败: " + ex.getMessage(), ex);
        }

        InfraFileRecordEntity record = new InfraFileRecordEntity();
        record.setOriginalName(originalName);
        record.setObjectKey(objectKey);
        record.setStorageProvider(target.storageProviderCode());
        record.setContentType(contentType);
        record.setFileSize(size);
        record.setSha256(sha256);
        try {
            fileRecordMapper.insert(record);
        } catch (RuntimeException ex) {
            // 元数据落库失败时补偿清理已写入的对象存储文件，避免残留孤儿对象
            try {
                provider.deleteObject(objectKey);
            } catch (Exception cleanupEx) {
                log.warn("Failed to cleanup orphan storage object [{}] after DB insert error: {}",
                        objectKey, cleanupEx.getMessage());
            }
            throw ex;
        }
        return toSummary(record, target.publicDomain());
    }

    /**
     * 分页查询当前租户下的文件元数据记录。
     *
     * @param query 分页与关键词查询条件
     * @return 文件记录分页结果
     */
    public PageResult<FileRecordSummary> pageFiles(PageQuery query) {
        LambdaQueryWrapper<InfraFileRecordEntity> wrapper = new LambdaQueryWrapper<>();
        if (query.getKeyword() != null && !query.getKeyword().isBlank()) {
            String kw = query.getKeyword().trim();
            wrapper.and(w -> w.like(InfraFileRecordEntity::getOriginalName, kw)
                    .or().like(InfraFileRecordEntity::getObjectKey, kw));
        }
        wrapper.orderByDesc(InfraFileRecordEntity::getCreatedAt, InfraFileRecordEntity::getId);
        Page<InfraFileRecordEntity> page = fileRecordMapper.selectPage(
                new Page<>(query.getPage(), query.getPageSize()), wrapper);
        return PageResult.from(page, this::toSummary);
    }

    /**
     * 按主键打开文件的流式读取句柄，使用 {@link StreamingResponseBody} 直接传输底层字节流，
     * 避免大文件在 JVM 堆上整体缓冲为 {@code byte[]} 引发 OOM。
     *
     * @param id 文件记录 ID
     * @return 流式文件描述符
     */
    public StreamingFile openStream(Long id) {
        InfraFileRecordEntity record = fileRecordMapper.selectById(id);
        if (record == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "文件记录不存在: " + id);
        }
        ObjectStorageProvider provider = resolveStorageProviderForRecord(record.getStorageProvider());
        // 先行打开底层存储流，确保对象缺失时在写入 HTTP 响应头前抛出 404 业务异常
        InputStream openedStream = provider.getObject(record.getObjectKey());
        String accurateMime = resolveStoredContentType(record);
        java.util.concurrent.atomic.AtomicBoolean closed = new java.util.concurrent.atomic.AtomicBoolean(false);
        Runnable closeStream = () -> {
            if (closed.compareAndSet(false, true)) {
                try {
                    openedStream.close();
                } catch (IOException ignored) {
                    // 忽略关闭底层流时的次生异常
                }
            }
        };
        StreamingResponseBody body = outputStream -> {
            try {
                openedStream.transferTo(outputStream);
                outputStream.flush();
            } finally {
                closeStream.run();
            }
        };
        return new StreamingFile(record.getOriginalName(), accurateMime, record.getFileSize(), body, closeStream);
    }

    /**
     * 按主键打开在线预览流（与 {@link #openStream(Long)} 一致按历史记录所属存储提供者精确路由）。
     *
     * @param id 文件记录 ID
     * @return 流式预览文件描述符
     */
    public StreamingFile preview(Long id) {
        return openStream(id);
    }

    /**
     * 按主键读取当前租户下的文件元数据与完整字节内容（面向小文件程序化读取兼容保留）。
     *
     * @param id 文件记录 ID
     * @return 下载载荷
     */
    public DownloadedFile download(Long id) {
        InfraFileRecordEntity record = fileRecordMapper.selectById(id);
        if (record == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "文件记录不存在: " + id);
        }
        ObjectStorageProvider provider = resolveStorageProviderForRecord(record.getStorageProvider());
        try (InputStream in = provider.getObject(record.getObjectKey())) {
            byte[] bytes = in.readAllBytes();
            return new DownloadedFile(
                    record.getOriginalName(),
                    resolveStoredContentType(record),
                    bytes);
        } catch (IOException ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR, "读取文件流失败: " + ex.getMessage(), ex);
        }
    }

    /**
     * 删除文件元数据与底层对象存储文件（按历史文件所属存储配置精确删除）。
     *
     * @param id 文件记录 ID
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteFile(Long id) {
        InfraFileRecordEntity record = fileRecordMapper.selectById(id);
        if (record == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "文件记录不存在: " + id);
        }
        String storageProviderName = record.getStorageProvider();
        String objectKey = record.getObjectKey();
        fileRecordMapper.deleteById(id);
        // 延迟至数据库事务提交后再删除底层对象存储文件，防止事务回滚后元数据仍在但物理文件已永久销毁
        AfterCommitExecutor.runAfterCommit(() -> {
            try {
                resolveStorageProviderForRecord(storageProviderName).deleteObject(objectKey);
            } catch (Exception ex) {
                log.warn("Post-commit object storage cleanup failed for provider={} key={}: {}",
                        storageProviderName, objectKey, ex.getMessage());
            }
        });
    }

    /**
     * 校验上传文件名的扩展名是否符合安全白名单（严格阻断无扩展名、可执行脚本与存储型 XSS 文件）。
     *
     * @param originalName 已规范化的原始文件名
     * @return 合法的小写扩展名（含点）
     */
    public String validateAndExtractSafeExtension(String originalName) {
        if (originalName == null || originalName.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "上传文件名不能为空且必须包含安全扩展名");
        }
        int dot = originalName.lastIndexOf('.');
        if (dot <= 0 || dot >= originalName.length() - 1) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "出于安全策略禁止上传缺少扩展名的文件: " + originalName);
        }
        String ext = originalName.substring(dot).toLowerCase(Locale.ROOT);
        if (ext.length() > 12 || !ext.matches("^\\.[a-z0-9]+$")) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "非法文件扩展名: " + ext);
        }

        Set<String> extraAllowed = new HashSet<>();
        if (storageProperties != null && storageProperties.getExtraAllowedExtensions() != null) {
            for (String item : storageProperties.getExtraAllowedExtensions()) {
                if (item != null && !item.isBlank()) {
                    String normalized = item.trim().toLowerCase(Locale.ROOT);
                    extraAllowed.add(normalized.startsWith(".") ? normalized : "." + normalized);
                }
            }
        }
        if (extraAllowed.contains(ext)) {
            return ext;
        }
        if (HIGH_RISK_EXTENSIONS.contains(ext) || !DEFAULT_ALLOWED_EXTENSIONS.contains(ext)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "出于安全策略禁止上传该文件类型: " + ext);
        }
        return ext;
    }

    /**
     * 严格基于已校验的安全扩展名推导 MIME 类型（彻底忽略客户端声明的 {@code declaredType}，防范存储型 XSS）。
     *
     * @param originalName 原始文件名
     * @param declaredType 已弃用的客户端声明 Content-Type（出于安全原因始终忽略）
     * @return 权威安全 MIME 类型字符串
     */
    public static String resolveAccurateContentType(String originalName, String declaredType) {
        return resolveAccurateContentType(originalName, (byte[]) null);
    }

    /**
     * 严格基于已校验的安全扩展名与文件头魔数推导 MIME 类型（支持 PNG / JPEG / GIF / WEBP / PDF 魔数核验）。
     *
     * <p>若文件声明为图片或 PDF 扩展名，但实际字节头不匹配对应格式魔数（如伪装成 .png 的 HTML 脚本），
     * 自动降级为 {@code application/octet-stream}，彻底阻断内联预览存储型 XSS。</p>
     *
     * @param originalName 原始文件名
     * @param magicHeader  文件前 16 字节魔数切片（为空时仅按扩展名权威映射表推导）
     * @return 权威安全 MIME 类型字符串
     */
    public static String resolveAccurateContentType(String originalName, byte[] magicHeader) {
        String ext = extractLowerExtension(originalName);
        if (ext.isEmpty()) {
            return MediaType.APPLICATION_OCTET_STREAM_VALUE;
        }
        String extMime = SAFE_EXTENSION_MIME_MAP.getOrDefault(ext, MediaType.APPLICATION_OCTET_STREAM_VALUE);
        if (MAGIC_VERIFIED_EXTENSIONS.contains(ext) && magicHeader != null && magicHeader.length > 0) {
            String sniffed = detectMagicContentType(magicHeader);
            if (sniffed == null || !sniffed.equals(extMime)) {
                return MediaType.APPLICATION_OCTET_STREAM_VALUE;
            }
            return sniffed;
        }
        return extMime;
    }

    private static String detectMagicContentType(byte[] header) {
        if (header == null || header.length < 3) {
            return null;
        }
        // PNG: 89 50 4E 47 0D 0A 1A 0A
        if (header.length >= 8
                && (header[0] & 0xFF) == 0x89
                && header[1] == 0x50
                && header[2] == 0x4E
                && header[3] == 0x47
                && header[4] == 0x0D
                && header[5] == 0x0A
                && header[6] == 0x1A
                && header[7] == 0x0A) {
            return "image/png";
        }
        // JPEG: FF D8 FF
        if ((header[0] & 0xFF) == 0xFF
                && (header[1] & 0xFF) == 0xD8
                && (header[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        // GIF: GIF87a / GIF89a
        if (header.length >= 6
                && header[0] == 'G' && header[1] == 'I' && header[2] == 'F'
                && header[3] == '8' && (header[4] == '7' || header[4] == '9')
                && header[5] == 'a') {
            return "image/gif";
        }
        // WEBP: RIFF....WEBP
        if (header.length >= 12
                && header[0] == 'R' && header[1] == 'I' && header[2] == 'F' && header[3] == 'F'
                && header[8] == 'W' && header[9] == 'E' && header[10] == 'B' && header[11] == 'P') {
            return "image/webp";
        }
        // PDF: %PDF-
        if (header.length >= 5
                && header[0] == '%' && header[1] == 'P' && header[2] == 'D'
                && header[3] == 'F' && header[4] == '-') {
            return "application/pdf";
        }
        return null;
    }

    private static String extractLowerExtension(String originalName) {
        if (originalName == null || originalName.isBlank()) {
            return "";
        }
        int dot = originalName.lastIndexOf('.');
        if (dot <= 0 || dot >= originalName.length() - 1) {
            return "";
        }
        return originalName.substring(dot).toLowerCase(Locale.ROOT);
    }

    private static int readHeaderBytes(InputStream in, byte[] buffer) throws IOException {
        int total = 0;
        while (total < buffer.length) {
            int n = in.read(buffer, total, buffer.length - total);
            if (n < 0) {
                break;
            }
            total += n;
        }
        return total;
    }

    private String resolveStoredContentType(InfraFileRecordEntity record) {
        if (MediaType.APPLICATION_OCTET_STREAM_VALUE.equalsIgnoreCase(record.getContentType())) {
            return MediaType.APPLICATION_OCTET_STREAM_VALUE;
        }
        return resolveAccurateContentType(record.getOriginalName(), (byte[]) null);
    }

    private ActiveUploadTarget resolveActiveUploadTarget() {
        if (storageConfigService != null) {
            Optional<InfraStorageConfigService.ResolvedStorage> resolved = storageConfigService.resolveActiveStorage();
            if (resolved.isPresent()) {
                InfraStorageConfigService.ResolvedStorage target = resolved.get();
                return new ActiveUploadTarget(target.storageProviderCode(), target.provider(), target.publicDomain());
            }
            String defaultCode = defaultStorageProvider.providerCode();
            String domain = storageConfigService.resolvePublicDomainByCode(defaultCode).orElse(null);
            return new ActiveUploadTarget(defaultCode, defaultStorageProvider, domain);
        }
        return new ActiveUploadTarget(defaultStorageProvider.providerCode(), defaultStorageProvider, null);
    }

    private ObjectStorageProvider resolveStorageProviderForRecord(String storageProviderCode) {
        if (storageConfigService != null && storageProviderCode != null && !storageProviderCode.isBlank()) {
            Optional<ObjectStorageProvider> resolved =
                    storageConfigService.resolveStorageProviderByCode(storageProviderCode);
            if (resolved.isPresent()) {
                return resolved.get();
            }
            if (storageProviderCode.trim().startsWith(InfraStorageConfigService.CONFIG_PROVIDER_PREFIX)) {
                throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND,
                        "历史文件所属对象存储配置不存在或已删除: " + storageProviderCode);
            }
        }
        return defaultStorageProvider;
    }

    private FileRecordSummary toSummary(InfraFileRecordEntity e) {
        String publicDomain = storageConfigService != null
                ? storageConfigService.resolvePublicDomainByCode(e.getStorageProvider()).orElse(null)
                : null;
        return toSummary(e, publicDomain);
    }

    private FileRecordSummary toSummary(InfraFileRecordEntity e, String publicDomain) {
        return new FileRecordSummary(
                e.getId(),
                e.getOriginalName(),
                e.getObjectKey(),
                e.getStorageProvider(),
                e.getContentType(),
                e.getFileSize(),
                e.getSha256(),
                e.getCreatedAt(),
                buildPublicUrl(publicDomain, e.getObjectKey())
        );
    }

    private String buildPublicUrl(String publicDomain, String objectKey) {
        if (publicDomain == null || publicDomain.isBlank() || objectKey == null || objectKey.isBlank()) {
            return null;
        }
        String cleanDomain = publicDomain.trim();
        while (cleanDomain.endsWith("/")) {
            cleanDomain = cleanDomain.substring(0, cleanDomain.length() - 1);
        }
        String cleanKey = objectKey.trim();
        while (cleanKey.startsWith("/")) {
            cleanKey = cleanKey.substring(1);
        }
        if (cleanDomain.isEmpty() || cleanKey.isEmpty()) {
            return null;
        }
        return cleanDomain + "/" + cleanKey;
    }

    private String sanitizeOriginalName(String raw) {
        if (raw == null || raw.isBlank()) {
            return "unnamed.bin";
        }
        String normalized = raw.replace("\\", "/");
        int slash = normalized.lastIndexOf('/');
        String base = slash >= 0 ? normalized.substring(slash + 1) : normalized;
        StringBuilder clean = new StringBuilder(base.length());
        for (int i = 0; i < base.length(); i++) {
            char ch = base.charAt(i);
            if (!Character.isISOControl(ch) && ch != '\0') {
                clean.append(ch);
            }
        }
        String result = clean.toString().replace("..", "").trim();
        if (result.isEmpty()) {
            return "unnamed.bin";
        }
        if (result.length() <= 255) {
            return result;
        }
        int dot = result.lastIndexOf('.');
        if (dot > 0 && result.length() - dot <= 16) {
            String ext = result.substring(dot);
            return result.substring(0, 255 - ext.length()) + ext;
        }
        return result.substring(0, 255);
    }

    private record ActiveUploadTarget(
            String storageProviderCode,
            ObjectStorageProvider provider,
            String publicDomain
    ) {
    }

    /**
     * 文件元数据摘要视图（支持按所属存储配置的公网域名自动拼装 {@code publicUrl}）。
     */
    public record FileRecordSummary(
            Long id,
            String originalName,
            String objectKey,
            String storageProvider,
            String contentType,
            Long fileSize,
            String sha256,
            LocalDateTime createdAt,
            String publicUrl
    ) {
        /** 向后兼容的 8 参数构造器。 */
        public FileRecordSummary(
                Long id,
                String originalName,
                String objectKey,
                String storageProvider,
                String contentType,
                Long fileSize,
                String sha256,
                LocalDateTime createdAt) {
            this(id, originalName, objectKey, storageProvider, contentType, fileSize, sha256, createdAt, null);
        }
    }

    /**
     * 字节数组下载载荷（兼容保留）。
     */
    public record DownloadedFile(String originalName, String contentType, byte[] bytes) {
    }

    /**
     * 流式文件下载/预览载荷（基于 {@link StreamingResponseBody} 零堆缓冲传输，支持异常路径自动关闭底层流）。
     */
    public record StreamingFile(
            String originalName,
            String contentType,
            Long fileSize,
            StreamingResponseBody body,
            Runnable closeAction
    ) implements AutoCloseable {

        public StreamingFile(String originalName, String contentType, Long fileSize, StreamingResponseBody body) {
            this(originalName, contentType, fileSize, body, null);
        }

        @Override
        public void close() {
            if (closeAction != null) {
                closeAction.run();
            }
        }
    }
}
