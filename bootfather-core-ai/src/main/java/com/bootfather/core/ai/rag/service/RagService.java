package com.bootfather.core.ai.rag.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.bootfather.core.ai.guard.PiiRedactionGuard;
import com.bootfather.core.ai.rag.domain.RagChunkEntity;
import com.bootfather.core.ai.rag.domain.RagDocumentEntity;
import com.bootfather.core.ai.rag.domain.RagKnowledgeBaseEntity;
import com.bootfather.core.ai.rag.embedding.VectorMathUtils;
import com.bootfather.core.ai.rag.mapper.RagChunkMapper;
import com.bootfather.core.ai.rag.mapper.RagDocumentMapper;
import com.bootfather.core.ai.rag.mapper.RagKnowledgeBaseMapper;
import com.bootfather.core.ai.rag.model.RagAccessEvaluator;
import com.bootfather.core.ai.rag.model.RagCitation;
import com.bootfather.core.ai.rag.model.RagSearchHit;
import com.bootfather.core.ai.rag.model.RagVisibilityScope;
import com.bootfather.core.ai.rag.model.TextChunk;
import com.bootfather.core.ai.rag.parse.DocumentTextExtractor;
import com.bootfather.core.ai.rag.parse.SemanticTextChunker;
import com.bootfather.core.ai.rag.seam.EmbeddingProvider;
import com.bootfather.core.ai.rag.seam.RagRerankerSeam;
import com.bootfather.core.ai.rag.seam.VectorStoreSeam;
import com.bootfather.core.ai.service.AiGatewayService;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 权限感知企业级 RAG 编排服务（知识库治理、文档解析切片向量化、RBAC 召回与带溯源引用问答）。
 *
 * <p>核心安全保障：
 * <ul>
 *   <li>知识库与文档查询均强制经过 {@link RagAccessEvaluator} 过滤，未授权知识库直接拒绝越权访问；</li>
 *   <li>文档入库自动继承知识库或单文档级权限标签并冗余至 {@code bf_rag_chunk}，确保向量检索前完成 SQL 级裁剪；</li>
 *   <li>溯源问答严格路由至 {@link AiGatewayService#complete}，自动复用 PII 脱敏、提示词注入拦截、部门配额熔断与
 *       {@code bf_ai_event_log} 不可篡改审计闭环。</li>
 * </ul>
 * </p>
 */
@Service
public class RagService {

    private static final int DEFAULT_TOP_K = 5;
    private static final int MAX_TOP_K = 20;
    private static final String NO_HIT_ANSWER =
            "未在当前账号权限范围内的知识库中检索到与问题相关的文档片段，无法基于授权资料作答。请确认知识库权限范围或调整检索关键词。";
    private static final String RAG_SYSTEM_PROMPT =
            "你是 BootFather 企业级权限感知知识库问答助手。请严格基于已通过 RBAC 权限校验的参考文档片段回答问题，"
                    + "并在回答中使用 [1]、[2] 等编号标注引用来源；若授权资料未覆盖问题，请明确说明，严禁编造未授权信息。";

    private final RagKnowledgeBaseMapper kbMapper;
    private final RagDocumentMapper documentMapper;
    private final RagChunkMapper chunkMapper;
    private final RagAccessEvaluator accessEvaluator;
    private final DocumentTextExtractor textExtractor;
    private final SemanticTextChunker textChunker;
    private final EmbeddingProvider embeddingProvider;
    private final VectorStoreSeam vectorStoreSeam;
    private final AiGatewayService aiGatewayService;
    private final ObjectProvider<RagRerankerSeam> rerankerProvider;
    private final PiiRedactionGuard piiRedactionGuard;

    public RagService(RagKnowledgeBaseMapper kbMapper,
                      RagDocumentMapper documentMapper,
                      RagChunkMapper chunkMapper,
                      RagAccessEvaluator accessEvaluator,
                      DocumentTextExtractor textExtractor,
                      SemanticTextChunker textChunker,
                      EmbeddingProvider embeddingProvider,
                      VectorStoreSeam vectorStoreSeam,
                      AiGatewayService aiGatewayService) {
        this(kbMapper, documentMapper, chunkMapper, accessEvaluator, textExtractor, textChunker,
                embeddingProvider, vectorStoreSeam, aiGatewayService, null, null);
    }

    public RagService(RagKnowledgeBaseMapper kbMapper,
                      RagDocumentMapper documentMapper,
                      RagChunkMapper chunkMapper,
                      RagAccessEvaluator accessEvaluator,
                      DocumentTextExtractor textExtractor,
                      SemanticTextChunker textChunker,
                      EmbeddingProvider embeddingProvider,
                      VectorStoreSeam vectorStoreSeam,
                      AiGatewayService aiGatewayService,
                      ObjectProvider<RagRerankerSeam> rerankerProvider) {
        this(kbMapper, documentMapper, chunkMapper, accessEvaluator, textExtractor, textChunker,
                embeddingProvider, vectorStoreSeam, aiGatewayService, rerankerProvider, null);
    }

    @Autowired
    public RagService(RagKnowledgeBaseMapper kbMapper,
                      RagDocumentMapper documentMapper,
                      RagChunkMapper chunkMapper,
                      RagAccessEvaluator accessEvaluator,
                      DocumentTextExtractor textExtractor,
                      SemanticTextChunker textChunker,
                      EmbeddingProvider embeddingProvider,
                      VectorStoreSeam vectorStoreSeam,
                      AiGatewayService aiGatewayService,
                      ObjectProvider<RagRerankerSeam> rerankerProvider,
                      ObjectProvider<PiiRedactionGuard> piiRedactionGuardProvider) {
        this.kbMapper = kbMapper;
        this.documentMapper = documentMapper;
        this.chunkMapper = chunkMapper;
        this.accessEvaluator = accessEvaluator;
        this.textExtractor = textExtractor;
        this.textChunker = textChunker;
        this.embeddingProvider = embeddingProvider;
        this.vectorStoreSeam = vectorStoreSeam;
        this.aiGatewayService = aiGatewayService;
        this.rerankerProvider = rerankerProvider;
        PiiRedactionGuard resolvedGuard = piiRedactionGuardProvider != null
                ? piiRedactionGuardProvider.getIfAvailable() : null;
        this.piiRedactionGuard = resolvedGuard != null ? resolvedGuard : new PiiRedactionGuard();
    }

    /**
     * 返回当前 RAG 运行时元数据（生效向量引擎、向量化模型编码与维度）。
     *
     * @return 运行时元数据
     */
    public RagRuntimeMeta getRuntimeMeta() {
        return new RagRuntimeMeta(
                vectorStoreSeam.engineName(),
                embeddingProvider.providerCode(),
                embeddingProvider.dimensions()
        );
    }

    /**
     * 查询当前登录主体可见的全部知识库（经 {@link RagAccessEvaluator} 严格过滤）。
     *
     * @param subject 当前认证主体
     * @return 可见知识库列表
     */
    public List<RagKnowledgeBaseView> listVisibleKnowledgeBases(AuthSubject subject) {
        List<RagKnowledgeBaseEntity> all = kbMapper.selectList(new LambdaQueryWrapper<RagKnowledgeBaseEntity>()
                .orderByAsc(RagKnowledgeBaseEntity::getId));
        return all.stream()
                .filter(kb -> accessEvaluator.canAccess(
                        subject,
                        kb.getTenantId(),
                        kb.getDepartmentId(),
                        RagVisibilityScope.fromStored(kb.getVisibilityScope()),
                        kb.getAllowedRoles(),
                        kb.getOwnerUserId()))
                .map(this::toKbView)
                .toList();
    }

    /**
     * 创建新的权限感知知识库。
     *
     * @param subject 当前认证主体
     * @param cmd     创建命令
     * @return 新建知识库视图
     */
    @Transactional(rollbackFor = Exception.class)
    public RagKnowledgeBaseView createKnowledgeBase(AuthSubject subject, SaveKnowledgeBaseCommand cmd) {
        if (cmd == null || cmd.kbCode() == null || cmd.kbCode().isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "kbCode 知识库编码不能为空");
        }
        if (cmd.kbName() == null || cmd.kbName().isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "kbName 知识库名称不能为空");
        }
        String kbCode = cmd.kbCode().trim().toLowerCase(Locale.ROOT);
        Long dupCount = kbMapper.selectCount(new LambdaQueryWrapper<RagKnowledgeBaseEntity>()
                .eq(RagKnowledgeBaseEntity::getKbCode, kbCode));
        if (dupCount != null && dupCount > 0L) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT, "知识库编码已存在: " + kbCode);
        }

        RagVisibilityScope scope = RagVisibilityScope.parseOrDefault(cmd.visibilityScope(), RagVisibilityScope.DEPARTMENT);
        Long deptId = cmd.departmentId() != null
                ? cmd.departmentId() : (subject.departmentId() == null ? 0L : subject.departmentId());
        if (scope == RagVisibilityScope.DEPARTMENT && (deptId == null || deptId <= 0L)) {
            // 未分配部门的用户未显式指定有效部门时，降级为 PRIVATE 避免写入 department_id=0 导致自锁或无归属共享
            scope = RagVisibilityScope.PRIVATE;
            deptId = 0L;
        }
        int chunkSize = (cmd.chunkSize() != null && cmd.chunkSize() >= 64)
                ? cmd.chunkSize() : SemanticTextChunker.DEFAULT_CHUNK_SIZE;
        int chunkOverlap = (cmd.chunkOverlap() != null && cmd.chunkOverlap() >= 0)
                ? Math.min(cmd.chunkOverlap(), chunkSize / 2) : SemanticTextChunker.DEFAULT_CHUNK_OVERLAP;

        RagKnowledgeBaseEntity entity = new RagKnowledgeBaseEntity();
        entity.setTenantId(accessEvaluator.resolveEffectiveTenantId(subject));
        entity.setKbCode(kbCode);
        entity.setKbName(cmd.kbName().trim());
        entity.setDescription(cmd.description() == null ? "" : cmd.description().trim());
        entity.setDepartmentId(deptId);
        entity.setVisibilityScope(scope.name());
        entity.setAllowedRoles(RagAccessEvaluator.normalizeRolesCsv(cmd.allowedRoles()));
        entity.setOwnerUserId(subject.userId() == null ? 0L : subject.userId());
        entity.setEmbeddingProvider(embeddingProvider.providerCode());
        entity.setEmbeddingDimensions(embeddingProvider.dimensions());
        entity.setChunkSize(chunkSize);
        entity.setChunkOverlap(chunkOverlap);
        entity.setDocumentCount(0);
        entity.setChunkCount(0);
        entity.setStatus(normalizeStatus(cmd.status()));
        kbMapper.insert(entity);
        return toKbView(entity);
    }

    /**
     * 更新指定知识库元信息与可见性策略。
     *
     * @param subject 当前认证主体
     * @param id      知识库主键
     * @param cmd     更新命令
     * @return 更新后的知识库视图
     */
    @Transactional(rollbackFor = Exception.class)
    public RagKnowledgeBaseView updateKnowledgeBase(AuthSubject subject, Long id, SaveKnowledgeBaseCommand cmd) {
        RagKnowledgeBaseEntity entity = requireManageableKnowledgeBase(subject, id);
        if (cmd == null) {
            return toKbView(entity);
        }
        String prevScope = entity.getVisibilityScope();
        Long prevDept = entity.getDepartmentId();
        String prevRoles = entity.getAllowedRoles();

        if (cmd.kbName() != null && !cmd.kbName().isBlank()) {
            entity.setKbName(cmd.kbName().trim());
        }
        if (cmd.description() != null) {
            entity.setDescription(cmd.description().trim());
        }
        if (cmd.departmentId() != null) {
            entity.setDepartmentId(cmd.departmentId());
        }
        if (cmd.visibilityScope() != null && !cmd.visibilityScope().isBlank()) {
            entity.setVisibilityScope(RagVisibilityScope.parseOrDefault(cmd.visibilityScope(), null).name());
        }
        if (cmd.allowedRoles() != null) {
            entity.setAllowedRoles(RagAccessEvaluator.normalizeRolesCsv(cmd.allowedRoles()));
        }
        if (RagVisibilityScope.DEPARTMENT.name().equals(entity.getVisibilityScope())
                && (entity.getDepartmentId() == null || entity.getDepartmentId() <= 0L)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "DEPARTMENT 可见性知识库必须指定有效的归属部门 ID");
        }
        if (cmd.chunkSize() != null && cmd.chunkSize() >= 64) {
            entity.setChunkSize(cmd.chunkSize());
        }
        if (cmd.chunkOverlap() != null && cmd.chunkOverlap() >= 0) {
            int maxOverlap = Math.max(0, (entity.getChunkSize() == null ? 500 : entity.getChunkSize()) / 2);
            entity.setChunkOverlap(Math.min(cmd.chunkOverlap(), maxOverlap));
        }
        if (cmd.status() != null && !cmd.status().isBlank()) {
            entity.setStatus(normalizeStatus(cmd.status()));
        }
        kbMapper.updateById(entity);

        // 防止知识库权限漂移且保护单文档更严密覆盖（PRIVATE / ROLE_RESTRICTED）：
        // 仅同步此前继承知识库旧 ACL（prevScope + prevDept + prevRoles 一致）的文档与切片，绝不误放宽定制保密文档
        boolean aclChanged = !Objects.equals(prevScope, entity.getVisibilityScope())
                || !Objects.equals(prevDept, entity.getDepartmentId())
                || !Objects.equals(prevRoles, entity.getAllowedRoles());
        if (aclChanged) {
            boolean downgradedToPrivate = RagVisibilityScope.PRIVATE.name().equals(entity.getVisibilityScope());
            LambdaUpdateWrapper<RagDocumentEntity> docUpdate = new LambdaUpdateWrapper<RagDocumentEntity>()
                    .eq(RagDocumentEntity::getKbId, entity.getId())
                    .eq(RagDocumentEntity::getVisibilityScope, prevScope)
                    .set(RagDocumentEntity::getVisibilityScope, entity.getVisibilityScope())
                    .set(RagDocumentEntity::getDepartmentId, entity.getDepartmentId())
                    .set(RagDocumentEntity::getAllowedRoles, entity.getAllowedRoles());
            if (downgradedToPrivate && entity.getOwnerUserId() != null) {
                // 降级为 PRIVATE 时将继承文档归属统一归口至知识库属主，防止双层 ACL 反而锁死知识库属主本人
                docUpdate.set(RagDocumentEntity::getOwnerUserId, entity.getOwnerUserId());
            }
            if (prevDept == null) {
                docUpdate.isNull(RagDocumentEntity::getDepartmentId);
            } else {
                docUpdate.eq(RagDocumentEntity::getDepartmentId, prevDept);
            }
            if (prevRoles == null) {
                docUpdate.isNull(RagDocumentEntity::getAllowedRoles);
            } else {
                docUpdate.eq(RagDocumentEntity::getAllowedRoles, prevRoles);
            }
            documentMapper.update(null, docUpdate);

            LambdaUpdateWrapper<RagChunkEntity> chunkUpdate = new LambdaUpdateWrapper<RagChunkEntity>()
                    .eq(RagChunkEntity::getKbId, entity.getId())
                    .eq(RagChunkEntity::getVisibilityScope, prevScope)
                    .set(RagChunkEntity::getVisibilityScope, entity.getVisibilityScope())
                    .set(RagChunkEntity::getDepartmentId, entity.getDepartmentId())
                    .set(RagChunkEntity::getAllowedRoles, entity.getAllowedRoles());
            if (downgradedToPrivate && entity.getOwnerUserId() != null) {
                chunkUpdate.set(RagChunkEntity::getOwnerUserId, entity.getOwnerUserId());
            }
            if (prevDept == null) {
                chunkUpdate.isNull(RagChunkEntity::getDepartmentId);
            } else {
                chunkUpdate.eq(RagChunkEntity::getDepartmentId, prevDept);
            }
            if (prevRoles == null) {
                chunkUpdate.isNull(RagChunkEntity::getAllowedRoles);
            } else {
                chunkUpdate.eq(RagChunkEntity::getAllowedRoles, prevRoles);
            }
            chunkMapper.update(null, chunkUpdate);
        }
        return toKbView(entity);
    }

    /**
     * 逻辑删除指定知识库及其下全部文档与向量切片。
     *
     * @param subject 当前认证主体
     * @param id      知识库主键
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteKnowledgeBase(AuthSubject subject, Long id) {
        RagKnowledgeBaseEntity entity = requireManageableKnowledgeBase(subject, id);
        vectorStoreSeam.deleteByKnowledgeBaseId(entity.getId());
        documentMapper.delete(new LambdaQueryWrapper<RagDocumentEntity>()
                .eq(RagDocumentEntity::getKbId, entity.getId()));
        kbMapper.deleteById(entity.getId());
    }

    /**
     * 查询指定知识库下当前登录主体可见的全部文档（双重经过知识库与文档级 RBAC 过滤）。
     *
     * @param subject 当前认证主体
     * @param kbId    知识库主键
     * @return 可见文档列表
     */
    public List<RagDocumentView> listVisibleDocuments(AuthSubject subject, Long kbId) {
        requireAccessibleKnowledgeBase(subject, kbId);
        List<RagDocumentEntity> docs = documentMapper.selectList(new LambdaQueryWrapper<RagDocumentEntity>()
                .eq(RagDocumentEntity::getKbId, kbId)
                .orderByDesc(RagDocumentEntity::getCreatedAt, RagDocumentEntity::getId));
        return docs.stream()
                .filter(doc -> accessEvaluator.canAccess(
                        subject,
                        doc.getTenantId(),
                        doc.getDepartmentId(),
                        RagVisibilityScope.fromStored(doc.getVisibilityScope()),
                        doc.getAllowedRoles(),
                        doc.getOwnerUserId()))
                .map(this::toDocView)
                .toList();
    }

    /**
     * 直接入库纯文本/Markdown 文档，自动完成语义切片、256 维向量化与向量存储写入。
     *
     * @param subject 当前认证主体
     * @param kbId    目标知识库 ID
     * @param cmd     文本入库命令
     * @return 已完成索引的文档视图
     */
    @Transactional(rollbackFor = Exception.class)
    public RagDocumentView ingestTextDocument(AuthSubject subject, Long kbId, IngestTextCommand cmd) {
        if (cmd == null || cmd.title() == null || cmd.title().isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "title 文档标题不能为空");
        }
        if (cmd.content() == null || cmd.content().isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "content 文档正文不能为空");
        }
        RagKnowledgeBaseEntity kb = requireActiveKnowledgeBaseForIngest(subject, kbId);
        if (cmd.content().length() > DocumentTextExtractor.MAX_EXTRACTED_CHARS) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "文本正文长度不能超过 " + DocumentTextExtractor.MAX_EXTRACTED_CHARS + " 字符");
        }
        String cleaned = textExtractor.normalizeText(cmd.content());
        if (cleaned.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "文档正文清洗后为空");
        }
        String sourceType = (cmd.sourceType() != null && !cmd.sourceType().isBlank())
                ? cmd.sourceType().trim().toUpperCase(Locale.ROOT) : "TEXT";
        byte[] rawBytes = cleaned.getBytes(StandardCharsets.UTF_8);
        return indexDocument(
                subject,
                kb,
                cmd.title().trim(),
                sourceType,
                "",
                "text/plain;charset=UTF-8",
                rawBytes.length,
                cleaned,
                cmd.visibilityScope(),
                cmd.departmentId(),
                cmd.allowedRoles()
        );
    }

    /**
     * 解析上传文档（支持 .txt / .md / .csv / .json / .pdf）并执行语义切片与向量入库。
     *
     * @param subject         当前认证主体
     * @param kbId            目标知识库 ID
     * @param file            上传文件
     * @param title           自定义标题（为空时自动提取文件名）
     * @param visibilityScope 可选单文档可见性覆盖
     * @param departmentId    可选单文档归属部门覆盖
     * @param allowedRoles    可选单文档角色白名单覆盖
     * @return 已完成索引的文档视图
     */
    @Transactional(rollbackFor = Exception.class)
    public RagDocumentView ingestFileDocument(AuthSubject subject,
                                              Long kbId,
                                              MultipartFile file,
                                              String title,
                                              String visibilityScope,
                                              Long departmentId,
                                              String allowedRoles) {
        if (file == null || file.isEmpty()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "上传文件不能为空");
        }
        RagKnowledgeBaseEntity kb = requireActiveKnowledgeBaseForIngest(subject, kbId);
        String originalFilename = file.getOriginalFilename() == null ? "unnamed.txt" : file.getOriginalFilename();
        String contentType = file.getContentType() == null ? "application/octet-stream" : file.getContentType();
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "读取上传文件失败: " + ex.getMessage(), ex);
        }

        String extracted = textExtractor.extract(originalFilename, contentType, bytes);
        String sourceType = textExtractor.detectSourceType(originalFilename, contentType);
        String resolvedTitle = (title != null && !title.isBlank()) ? title.trim() : stripExtension(originalFilename);

        return indexDocument(
                subject,
                kb,
                resolvedTitle,
                sourceType,
                originalFilename,
                contentType,
                bytes.length,
                extracted,
                visibilityScope,
                departmentId,
                allowedRoles
        );
    }

    /**
     * 逻辑删除指定文档及其对应的全部向量切片，并同步刷新知识库文档与切片计数。
     *
     * @param subject 当前认证主体
     * @param docId   文档主键
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteDocument(AuthSubject subject, Long docId) {
        RagDocumentEntity doc = documentMapper.selectById(docId);
        if (doc == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "知识库文档不存在: " + docId);
        }
        RagKnowledgeBaseEntity kb = assertParentKnowledgeBaseAccessible(subject, doc.getKbId(), true);
        boolean allowed = accessEvaluator.canAccess(
                subject,
                doc.getTenantId(),
                doc.getDepartmentId(),
                RagVisibilityScope.fromStored(doc.getVisibilityScope()),
                doc.getAllowedRoles(),
                doc.getOwnerUserId());
        if (!allowed || !isOwnerOrKbOwnerOrAdmin(subject, doc.getOwnerUserId(), kb.getOwnerUserId())) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN, "仅文档上传者、知识库所有者或超级管理员可删除该文档");
        }
        vectorStoreSeam.deleteByDocumentId(doc.getId());
        documentMapper.deleteById(doc.getId());
        refreshKnowledgeBaseCounts(doc.getKbId());
    }

    /**
     * 查询指定文档下全部切片列表（严格校验文档级 RBAC 访问权限）。
     *
     * @param subject 当前认证主体
     * @param docId   文档主键
     * @return 按切片序号升序排列的切片视图列表
     */
    public List<RagChunkView> listDocumentChunks(AuthSubject subject, Long docId) {
        RagDocumentEntity doc = requireAccessibleDocument(subject, docId);
        return chunkMapper.selectList(new LambdaQueryWrapper<RagChunkEntity>()
                        .eq(RagChunkEntity::getDocumentId, doc.getId())
                        .orderByAsc(RagChunkEntity::getChunkIndex, RagChunkEntity::getId))
                .stream()
                .map(this::toChunkView)
                .toList();
    }

    /**
     * 编辑单条向量切片正文并自动重新计算向量与写回向量存储（同时兼容 MySQL JSON 与 PG native pgvector）。
     *
     * @param subject 当前认证主体
     * @param chunkId 切片主键
     * @param content 新切片正文
     * @return 更新后的切片视图
     */
    @Transactional(rollbackFor = Exception.class)
    public RagChunkView updateChunk(AuthSubject subject, Long chunkId, String content) {
        String cleaned = textExtractor.normalizeText(content);
        if (cleaned.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "切片正文内容不能为空");
        }
        if (cleaned.length() > 16_000) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "单条切片正文长度不能超过 16000 字符");
        }
        RagChunkEntity chunk = requireManageableChunk(subject, chunkId);
        // 发往外部向量模型前先执行 PII 脱敏，防止个人敏感信息随 Embedding 请求外泄
        String textForEmbedding = piiRedactionGuard != null
                ? piiRedactionGuard.redactText(cleaned).text() : cleaned;
        float[] reEmbedded = embeddingProvider.embed(textForEmbedding);
        chunk.setContent(cleaned);
        chunk.setTokenCount(Math.max(1, (cleaned.length() + 1) / 2));
        chunk.setEmbeddingVector(reEmbedded);
        chunk.setEmbeddingJson(VectorMathUtils.toVectorLiteral(reEmbedded));
        vectorStoreSeam.upsertChunks(List.of(chunk));
        return toChunkView(chunk);
    }

    /**
     * 逻辑删除单条向量切片，并同步刷新父文档与所属知识库的切片计数。
     *
     * @param subject 当前认证主体
     * @param chunkId 切片主键
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteChunk(AuthSubject subject, Long chunkId) {
        RagChunkEntity chunk = requireManageableChunk(subject, chunkId);
        chunkMapper.deleteById(chunk.getId());
        refreshDocumentChunkCount(chunk.getDocumentId());
        refreshKnowledgeBaseCounts(chunk.getKbId());
    }

    /**
     * 执行权限感知混合检索（向量召回 + 词法/向量 RRF 重排，绝不返回未授权部门/角色/私有/跨租户切片）。
     *
     * @param subject 当前认证主体
     * @param request 检索请求
     * @return 命中切片与生效向量引擎信息
     */
    public RagSearchResponse search(AuthSubject subject, RagSearchRequest request) {
        if (request == null || request.query() == null || request.query().isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "query 检索内容不能为空");
        }
        int topK = resolveTopK(request.topK());
        RagRerankerSeam reranker = rerankerProvider == null ? null : rerankerProvider.getIfAvailable();
        int recallLimit = reranker == null ? topK : Math.min(60, Math.max(topK * 3, 15));
        // 向量检索前先执行 PII 脱敏，防止调用外部 Embedding 供应商时明文泄露手机号/身份证/邮箱
        String safeQuery = piiRedactionGuard.redactText(request.query()).text();
        float[] queryVector = embeddingProvider.embed(safeQuery);
        List<RagSearchHit> recalled = vectorStoreSeam.searchAuthorized(
                subject, queryVector, safeQuery, request.kbIds(), recallLimit);
        List<RagSearchHit> finalHits = reranker == null
                ? recalled : reranker.rerank(safeQuery, recalled, topK);
        return new RagSearchResponse(finalHits, vectorStoreSeam.engineName());
    }

    /**
     * 执行权限感知 SSE 流式知识库问答：先发射 {@code citations} 溯源事件，再逐 token 流式推送 {@code delta}，
     * 最后发射 {@code meta} 与 {@code done} 完结事件。
     *
     * @param subject 当前认证主体
     * @param request 问答请求
     * @return Spring MVC {@link SseEmitter} 流发射器
     */
    public SseEmitter queryStream(AuthSubject subject, RagQueryRequest request) {
        if (request == null || request.question() == null || request.question().isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "question 提问内容不能为空");
        }
        String question = request.question().trim();
        RagSearchResponse searchResp = search(subject, new RagSearchRequest(question, request.kbIds(), request.topK()));
        List<RagSearchHit> hits = searchResp.hits();

        if (hits.isEmpty()) {
            SseEmitter emptyEmitter = new SseEmitter(30_000L);
            Thread.ofVirtual().name("bf-rag-sse-empty").start(() -> {
                try {
                    Map<String, Object> citPayload = new LinkedHashMap<>();
                    citPayload.put("citations", List.of());
                    citPayload.put("retrievedCount", 0);
                    citPayload.put("vectorEngine", searchResp.vectorEngine());
                    emptyEmitter.send(SseEmitter.event().name("citations").data(citPayload));
                    emptyEmitter.send(SseEmitter.event().name("delta").data(Map.of(
                            "delta", NO_HIT_ANSWER, "providerCode", "rag-no-hit", "modelName", "none")));
                    emptyEmitter.send(SseEmitter.event().name("done").data(Map.of(
                            "content", NO_HIT_ANSWER, "retrievedCount", 0,
                            "vectorEngine", searchResp.vectorEngine(), "finishReason", "no_hit")));
                    emptyEmitter.complete();
                } catch (Exception ex) {
                    emptyEmitter.completeWithError(ex);
                }
            });
            return emptyEmitter;
        }

        List<RagCitation> citations = buildCitations(hits);
        String groundedPrompt = buildGroundedPrompt(question, hits);
        Map<String, Object> citationEvent = new LinkedHashMap<>();
        citationEvent.put("citations", citations);
        citationEvent.put("retrievedCount", hits.size());
        citationEvent.put("vectorEngine", searchResp.vectorEngine());

        AiGatewayService.AiChatRequest chatRequest = new AiGatewayService.AiChatRequest(
                null,
                groundedPrompt,
                RAG_SYSTEM_PROMPT,
                request.providerCode(),
                request.modelName(),
                request.temperature(),
                request.maxTokens()
        );
        return aiGatewayService.streamStatelessWithInitialEvent(subject, chatRequest, "citations", citationEvent);
    }

    /**
     * 执行权限感知带引用溯源的知识库问答（全链路经过 {@link AiGatewayService#complete} 安全护栏与审计落库）。
     *
     * @param subject 当前认证主体
     * @param request 问答请求
     * @return 带编号引用来源、模型元信息与审计事件 ID 的问答响应
     */
    public RagQueryResponse query(AuthSubject subject, RagQueryRequest request) {
        if (request == null || request.question() == null || request.question().isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "question 提问内容不能为空");
        }
        String question = request.question().trim();
        RagSearchResponse searchResp = search(subject, new RagSearchRequest(question, request.kbIds(), request.topK()));
        List<RagSearchHit> hits = searchResp.hits();

        if (hits.isEmpty()) {
            return new RagQueryResponse(
                    NO_HIT_ANSWER,
                    List.of(),
                    0,
                    "rag-no-hit",
                    "none",
                    null,
                    searchResp.vectorEngine()
            );
        }

        List<RagCitation> citations = buildCitations(hits);
        String groundedPrompt = buildGroundedPrompt(question, hits);

        AiGatewayService.AiChatReply reply = aiGatewayService.complete(
                subject,
                new AiGatewayService.AiChatRequest(
                        null,
                        groundedPrompt,
                        RAG_SYSTEM_PROMPT,
                        request.providerCode(),
                        request.modelName(),
                        request.temperature(),
                        request.maxTokens()
                )
        );

        return new RagQueryResponse(
                reply.content(),
                citations,
                hits.size(),
                reply.providerCode(),
                reply.modelName(),
                reply.eventLogId(),
                searchResp.vectorEngine()
        );
    }

    private RagDocumentView indexDocument(AuthSubject subject,
                                          RagKnowledgeBaseEntity kb,
                                          String title,
                                          String sourceType,
                                          String originalFilename,
                                          String contentType,
                                          long fileSize,
                                          String cleanText,
                                          String visibilityOverride,
                                          Long departmentOverride,
                                          String allowedRolesOverride) {
        RagVisibilityScope inheritedScope = RagVisibilityScope.fromStored(kb.getVisibilityScope());
        RagVisibilityScope effectiveScope = RagVisibilityScope.parseOrDefault(visibilityOverride, inheritedScope);
        // 安全红线：文档级可见性覆盖仅允许与所属知识库平级或更严格收窄，严禁向更大范围越权外扩（例如在私有/部门库中写入 PUBLIC 文档）
        assertDocumentVisibilityDoesNotWidenKb(inheritedScope, effectiveScope);
        Long effectiveDeptId = departmentOverride != null
                ? departmentOverride : (kb.getDepartmentId() == null ? 0L : kb.getDepartmentId());
        if (effectiveScope == RagVisibilityScope.DEPARTMENT && (effectiveDeptId == null || effectiveDeptId <= 0L)) {
            if (subject.departmentId() != null && subject.departmentId() > 0L) {
                effectiveDeptId = subject.departmentId();
            } else {
                throw new BootFatherException(StandardErrorCode.VALIDATION_FAILED,
                        "DEPARTMENT 可见性文档必须指定有效部门 ID");
            }
        }
        String effectiveRoles = allowedRolesOverride != null
                ? RagAccessEvaluator.normalizeRolesCsv(allowedRolesOverride)
                : RagAccessEvaluator.normalizeRolesCsv(kb.getAllowedRoles());
        long tenantId = accessEvaluator.resolveEffectiveTenantId(subject);
        long ownerUserId = subject.userId() == null ? 0L : subject.userId();

        int chunkSize = kb.getChunkSize() == null ? SemanticTextChunker.DEFAULT_CHUNK_SIZE : kb.getChunkSize();
        int chunkOverlap = kb.getChunkOverlap() == null ? SemanticTextChunker.DEFAULT_CHUNK_OVERLAP : kb.getChunkOverlap();
        List<TextChunk> textChunks = textChunker.chunk(cleanText, chunkSize, chunkOverlap);

        RagDocumentEntity doc = new RagDocumentEntity();
        doc.setTenantId(tenantId);
        doc.setKbId(kb.getId());
        doc.setTitle(truncate(title, 250));
        doc.setSourceType(sourceType);
        doc.setOriginalFilename(truncate(originalFilename, 250));
        doc.setContentType(truncate(contentType, 120));
        doc.setFileSize(fileSize);
        doc.setContentSha256(sha256Hex(cleanText));
        doc.setDepartmentId(effectiveDeptId);
        doc.setVisibilityScope(effectiveScope.name());
        doc.setAllowedRoles(effectiveRoles);
        doc.setOwnerUserId(ownerUserId);
        doc.setChunkCount(textChunks.size());
        doc.setCharCount(cleanText.length());
        doc.setIndexStatus("INDEXED");
        doc.setErrorMessage("");
        documentMapper.insert(doc);

        LocalDateTime now = LocalDateTime.now();
        List<RagChunkEntity> chunkEntities = new ArrayList<>(textChunks.size());
        for (TextChunk tc : textChunks) {
            // 发往外部向量模型前执行 PII 脱敏，阻断原始手机号/身份证/银行卡/邮箱随 Embedding 请求外泄
            String textForEmbedding = piiRedactionGuard != null
                    ? piiRedactionGuard.redactText(tc.content()).text() : tc.content();
            float[] vec = embeddingProvider.embed(textForEmbedding);
            RagChunkEntity chunk = new RagChunkEntity();
            chunk.setId(IdWorker.getId());
            chunk.setTenantId(tenantId);
            chunk.setKbId(kb.getId());
            chunk.setDocumentId(doc.getId());
            chunk.setDocumentTitle(doc.getTitle());
            chunk.setChunkIndex(tc.index());
            chunk.setContent(tc.content());
            chunk.setTokenCount(tc.tokenCount());
            chunk.setDepartmentId(effectiveDeptId);
            chunk.setVisibilityScope(effectiveScope.name());
            chunk.setAllowedRoles(effectiveRoles);
            chunk.setOwnerUserId(ownerUserId);
            chunk.setEmbeddingVector(vec);
            chunk.setEmbeddingJson(VectorMathUtils.toVectorLiteral(vec));
            chunk.setDeleted(0);
            chunk.setCreatedAt(now);
            chunkEntities.add(chunk);
        }

        vectorStoreSeam.upsertChunks(chunkEntities);
        refreshKnowledgeBaseCounts(kb.getId());
        return toDocView(doc);
    }

    private List<RagCitation> buildCitations(List<RagSearchHit> hits) {
        List<RagCitation> citations = new ArrayList<>(hits.size());
        for (int i = 0; i < hits.size(); i++) {
            RagSearchHit hit = hits.get(i);
            citations.add(new RagCitation(
                    i + 1,
                    hit.chunkId(),
                    hit.kbId(),
                    hit.documentId(),
                    hit.documentTitle(),
                    hit.chunkIndex(),
                    hit.content(),
                    hit.score(),
                    hit.departmentId(),
                    hit.visibilityScope()
            ));
        }
        return citations;
    }

    private String buildGroundedPrompt(String question, List<RagSearchHit> hits) {
        StringBuilder groundedPrompt = new StringBuilder();
        groundedPrompt.append("用户问题：").append(question).append("\n\n");
        groundedPrompt.append("已通过 RBAC 权限校验的参考文档片段：\n");
        for (int i = 0; i < hits.size(); i++) {
            RagSearchHit hit = hits.get(i);
            groundedPrompt.append('[').append(i + 1).append("] 《")
                    .append(hit.documentTitle())
                    .append("》 (Chunk #").append(hit.chunkIndex()).append("):\n")
                    .append(hit.content())
                    .append("\n\n");
        }
        groundedPrompt.append("请严格结合上述参考资料回答问题并标注 [1]、[2] 引用编号。");
        return groundedPrompt.toString();
    }

    private void assertDocumentVisibilityDoesNotWidenKb(RagVisibilityScope kbScope, RagVisibilityScope docScope) {
        if (kbScope == RagVisibilityScope.PUBLIC || docScope == RagVisibilityScope.PRIVATE || kbScope == docScope) {
            return;
        }
        if (docScope == RagVisibilityScope.PUBLIC) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                    "禁止在受限知识库（" + kbScope.name() + "）中上传 PUBLIC 公开文档");
        }
        if (kbScope == RagVisibilityScope.PRIVATE) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                    "私有知识库仅允许写入 PRIVATE 文档，禁止放宽至 " + docScope.name());
        }
    }

    private RagKnowledgeBaseEntity assertParentKnowledgeBaseAccessible(
            AuthSubject subject, Long kbId, boolean allowDisabledForOwner) {
        RagKnowledgeBaseEntity kb = kbId == null ? null : kbMapper.selectById(kbId);
        if (kb == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "所属知识库不存在: " + kbId);
        }
        boolean kbAllowed = accessEvaluator.canAccess(
                subject,
                kb.getTenantId(),
                kb.getDepartmentId(),
                RagVisibilityScope.fromStored(kb.getVisibilityScope()),
                kb.getAllowedRoles(),
                kb.getOwnerUserId());
        boolean isOwnerOrAdmin = accessEvaluator.isSuperAdmin(subject)
                || (kb.getOwnerUserId() != null && kb.getOwnerUserId().equals(subject.userId()));
        if (!kbAllowed) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN, "无权访问目标知识库: " + kbId);
        }
        if (!"ACTIVE".equalsIgnoreCase(kb.getStatus()) && !(allowDisabledForOwner && isOwnerOrAdmin)) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN, "目标知识库已停用，禁止访问其文档或切片: " + kbId);
        }
        return kb;
    }

    private RagDocumentEntity requireAccessibleDocument(AuthSubject subject, Long docId) {
        RagDocumentEntity doc = documentMapper.selectById(docId);
        if (doc == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "知识库文档不存在: " + docId);
        }
        assertParentKnowledgeBaseAccessible(subject, doc.getKbId(), true);
        boolean allowed = accessEvaluator.canAccess(
                subject,
                doc.getTenantId(),
                doc.getDepartmentId(),
                RagVisibilityScope.fromStored(doc.getVisibilityScope()),
                doc.getAllowedRoles(),
                doc.getOwnerUserId());
        if (!allowed) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN, "无权访问目标知识库文档: " + docId);
        }
        return doc;
    }

    private RagChunkEntity requireManageableChunk(AuthSubject subject, Long chunkId) {
        RagChunkEntity chunk = chunkMapper.selectById(chunkId);
        if (chunk == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "知识库切片不存在: " + chunkId);
        }
        RagKnowledgeBaseEntity kb = assertParentKnowledgeBaseAccessible(subject, chunk.getKbId(), true);
        boolean allowed = accessEvaluator.canAccess(
                subject,
                chunk.getTenantId(),
                chunk.getDepartmentId(),
                RagVisibilityScope.fromStored(chunk.getVisibilityScope()),
                chunk.getAllowedRoles(),
                chunk.getOwnerUserId());
        if (!allowed || !isOwnerOrKbOwnerOrAdmin(subject, chunk.getOwnerUserId(), kb.getOwnerUserId())) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN, "仅切片/文档属主、知识库所有者或超级管理员可修改或删除该切片: " + chunkId);
        }
        return chunk;
    }

    private boolean isOwnerOrKbOwnerOrAdmin(AuthSubject subject, Long itemOwnerId, Long kbOwnerId) {
        if (accessEvaluator.isSuperAdmin(subject)) {
            return true;
        }
        if (subject == null || subject.userId() == null) {
            return false;
        }
        return Objects.equals(subject.userId(), itemOwnerId) || Objects.equals(subject.userId(), kbOwnerId);
    }

    private void refreshDocumentChunkCount(Long documentId) {
        if (documentId == null) {
            return;
        }
        RagDocumentEntity doc = documentMapper.selectById(documentId);
        if (doc == null) {
            return;
        }
        Long chunkCount = chunkMapper.selectCount(new LambdaQueryWrapper<RagChunkEntity>()
                .eq(RagChunkEntity::getDocumentId, documentId));
        doc.setChunkCount(chunkCount == null ? 0 : Math.toIntExact(chunkCount));
        documentMapper.updateById(doc);
    }

    private RagChunkView toChunkView(RagChunkEntity entity) {
        return new RagChunkView(
                entity.getId(),
                entity.getKbId(),
                entity.getDocumentId(),
                entity.getDocumentTitle(),
                entity.getChunkIndex() == null ? 0 : entity.getChunkIndex(),
                entity.getContent(),
                entity.getTokenCount() == null ? 0 : entity.getTokenCount(),
                entity.getDepartmentId(),
                entity.getVisibilityScope(),
                entity.getAllowedRoles(),
                entity.getCreatedAt()
        );
    }

    private void refreshKnowledgeBaseCounts(Long kbId) {
        RagKnowledgeBaseEntity kb = kbMapper.selectById(kbId);
        if (kb == null) {
            return;
        }
        Long docCount = documentMapper.selectCount(new LambdaQueryWrapper<RagDocumentEntity>()
                .eq(RagDocumentEntity::getKbId, kbId));
        Long chunkCount = chunkMapper.selectCount(new LambdaQueryWrapper<RagChunkEntity>()
                .eq(RagChunkEntity::getKbId, kbId));
        kb.setDocumentCount(docCount == null ? 0 : Math.toIntExact(docCount));
        kb.setChunkCount(chunkCount == null ? 0 : Math.toIntExact(chunkCount));
        kbMapper.updateById(kb);
    }

    private RagKnowledgeBaseEntity requireAccessibleKnowledgeBase(AuthSubject subject, Long kbId) {
        return assertParentKnowledgeBaseAccessible(subject, kbId, true);
    }

    private RagKnowledgeBaseEntity requireActiveKnowledgeBaseForIngest(AuthSubject subject, Long kbId) {
        return assertParentKnowledgeBaseAccessible(subject, kbId, false);
    }

    /**
     * 修改/删除知识库必须为知识库所有者或同租户超级管理员（防普通只读可见成员篡改公共/部门知识库 ACL 或删库）。
     */
    private RagKnowledgeBaseEntity requireManageableKnowledgeBase(AuthSubject subject, Long kbId) {
        RagKnowledgeBaseEntity kb = requireAccessibleKnowledgeBase(subject, kbId);
        if (accessEvaluator.isSuperAdmin(subject)) {
            return kb;
        }
        if (subject != null && subject.userId() != null && Objects.equals(subject.userId(), kb.getOwnerUserId())) {
            return kb;
        }
        throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                "仅知识库所有者或超级管理员可修改或删除该知识库: " + kbId);
    }

    private int resolveTopK(Integer requested) {
        if (requested == null || requested <= 0) {
            return DEFAULT_TOP_K;
        }
        return Math.min(requested, MAX_TOP_K);
    }

    private String normalizeStatus(String status) {
        if (status == null || status.isBlank()) {
            return "ACTIVE";
        }
        return "DISABLED".equalsIgnoreCase(status.trim()) ? "DISABLED" : "ACTIVE";
    }

    private String stripExtension(String filename) {
        if (filename == null || filename.isBlank()) {
            return "未命名文档";
        }
        String trimmed = filename.trim();
        int slash = Math.max(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'));
        String base = slash >= 0 ? trimmed.substring(slash + 1) : trimmed;
        int dot = base.lastIndexOf('.');
        return dot > 0 ? base.substring(0, dot) : base;
    }

    private String sha256Hex(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }

    private String truncate(String text, int maxLen) {
        if (text == null) {
            return "";
        }
        return text.length() <= maxLen ? text : text.substring(0, maxLen);
    }

    private RagKnowledgeBaseView toKbView(RagKnowledgeBaseEntity entity) {
        return new RagKnowledgeBaseView(
                entity.getId(),
                entity.getKbCode(),
                entity.getKbName(),
                entity.getDescription(),
                entity.getDepartmentId(),
                entity.getVisibilityScope(),
                entity.getAllowedRoles(),
                entity.getOwnerUserId(),
                entity.getEmbeddingProvider(),
                entity.getEmbeddingDimensions() == null ? 256 : entity.getEmbeddingDimensions(),
                entity.getChunkSize() == null ? SemanticTextChunker.DEFAULT_CHUNK_SIZE : entity.getChunkSize(),
                entity.getChunkOverlap() == null ? SemanticTextChunker.DEFAULT_CHUNK_OVERLAP : entity.getChunkOverlap(),
                entity.getDocumentCount() == null ? 0 : entity.getDocumentCount(),
                entity.getChunkCount() == null ? 0 : entity.getChunkCount(),
                entity.getStatus(),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }

    private RagDocumentView toDocView(RagDocumentEntity entity) {
        return new RagDocumentView(
                entity.getId(),
                entity.getKbId(),
                entity.getTitle(),
                entity.getSourceType(),
                entity.getOriginalFilename(),
                entity.getOriginalFilename(),
                entity.getContentType(),
                entity.getFileSize() == null ? 0L : entity.getFileSize(),
                entity.getDepartmentId(),
                entity.getVisibilityScope(),
                entity.getAllowedRoles(),
                entity.getOwnerUserId(),
                entity.getChunkCount() == null ? 0 : entity.getChunkCount(),
                entity.getCharCount() == null ? 0 : entity.getCharCount(),
                entity.getIndexStatus(),
                entity.getIndexStatus(),
                entity.getErrorMessage(),
                entity.getCreatedAt()
        );
    }

    public record RagRuntimeMeta(String vectorEngine, String embeddingProvider, int embeddingDimensions) {
    }

    public record SaveKnowledgeBaseCommand(
            String kbCode,
            String kbName,
            String description,
            Long departmentId,
            String visibilityScope,
            String allowedRoles,
            Integer chunkSize,
            Integer chunkOverlap,
            String status
    ) {
    }

    public record IngestTextCommand(
            String title,
            String content,
            String sourceType,
            String visibilityScope,
            Long departmentId,
            String allowedRoles
    ) {
    }

    public record RagSearchRequest(String query, List<Long> kbIds, Integer topK) {
    }

    public record RagSearchResponse(List<RagSearchHit> hits, String vectorEngine) {
    }

    public record RagQueryRequest(
            String question,
            List<Long> kbIds,
            Integer topK,
            String providerCode,
            String modelName,
            Double temperature,
            Integer maxTokens
    ) {
    }

    public record RagQueryResponse(
            String answer,
            List<RagCitation> citations,
            int retrievedCount,
            String providerCode,
            String modelName,
            Long eventLogId,
            String vectorEngine
    ) {
    }

    public record RagKnowledgeBaseView(
            Long id,
            String kbCode,
            String kbName,
            String description,
            Long departmentId,
            String visibilityScope,
            String allowedRoles,
            Long ownerUserId,
            String embeddingProvider,
            int embeddingDimensions,
            int chunkSize,
            int chunkOverlap,
            int documentCount,
            int chunkCount,
            String status,
            LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) {
    }

    public record RagDocumentView(
            Long id,
            Long kbId,
            String title,
            String sourceType,
            String originalFilename,
            String fileName,
            String contentType,
            long fileSize,
            Long departmentId,
            String visibilityScope,
            String allowedRoles,
            Long ownerUserId,
            int chunkCount,
            int charCount,
            String status,
            String indexStatus,
            String errorMessage,
            LocalDateTime createdAt
    ) {
    }

    public record RagChunkView(
            Long id,
            Long kbId,
            Long documentId,
            String documentTitle,
            int chunkIndex,
            String content,
            int tokenCount,
            Long departmentId,
            String visibilityScope,
            String allowedRoles,
            LocalDateTime createdAt
    ) {
    }
}
