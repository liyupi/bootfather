package com.bootfather.core.ai.rag.web;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.bootfather.core.ai.rag.service.RagService;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import com.bootfather.core.framework.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 权限感知企业级 RAG 知识库、文档切片入库与带引用溯源问答 REST 控制器。
 */
@Tag(name = "AI RAG", description = "权限感知知识库管理、文档解析向量化与带引用溯源问答")
@RestController
@RequestMapping("/api/v1/rag")
public class RagController {

    private final RagService ragService;

    public RagController(RagService ragService) {
        this.ragService = ragService;
    }

    @Operation(summary = "查询当前 RAG 向量检索引擎与向量化模型运行时元数据")
    @SaCheckPermission("ai:rag:read")
    @GetMapping("/meta")
    public ApiResponse<RagService.RagRuntimeMeta> runtimeMeta() {
        return ApiResponse.ok(ragService.getRuntimeMeta());
    }

    @Operation(summary = "查询当前登录主体权限范围内可见的知识库列表")
    @SaCheckPermission("ai:rag:read")
    @GetMapping("/kbs")
    public ApiResponse<List<RagService.RagKnowledgeBaseView>> listKnowledgeBases() {
        AuthSubject subject = AuthContextHelper.requireSubject();
        return ApiResponse.ok(ragService.listVisibleKnowledgeBases(subject));
    }

    @Operation(summary = "新建权限感知知识库")
    @SaCheckPermission("ai:rag:write")
    @PostMapping("/kbs")
    public ApiResponse<RagService.RagKnowledgeBaseView> createKnowledgeBase(
            @Valid @RequestBody CreateKnowledgeBasePayload payload) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        RagService.SaveKnowledgeBaseCommand cmd = new RagService.SaveKnowledgeBaseCommand(
                payload.kbCode(),
                payload.kbName(),
                payload.description(),
                payload.departmentId(),
                payload.visibilityScope(),
                payload.allowedRoles(),
                payload.chunkSize(),
                payload.chunkOverlap(),
                payload.status()
        );
        return ApiResponse.ok(ragService.createKnowledgeBase(subject, cmd));
    }

    @Operation(summary = "更新知识库元信息与可见性策略")
    @SaCheckPermission("ai:rag:write")
    @PutMapping("/kbs/{id}")
    public ApiResponse<RagService.RagKnowledgeBaseView> updateKnowledgeBase(
            @PathVariable Long id,
            @RequestBody UpdateKnowledgeBasePayload payload) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        RagService.SaveKnowledgeBaseCommand cmd = new RagService.SaveKnowledgeBaseCommand(
                payload.kbCode(),
                payload.kbName(),
                payload.description(),
                payload.departmentId(),
                payload.visibilityScope(),
                payload.allowedRoles(),
                payload.chunkSize(),
                payload.chunkOverlap(),
                payload.status()
        );
        return ApiResponse.ok(ragService.updateKnowledgeBase(subject, id, cmd));
    }

    @Operation(summary = "逻辑删除知识库及其关联文档与向量切片")
    @SaCheckPermission("ai:rag:write")
    @DeleteMapping("/kbs/{id}")
    public ApiResponse<Void> deleteKnowledgeBase(@PathVariable Long id) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        ragService.deleteKnowledgeBase(subject, id);
        return ApiResponse.ok();
    }

    @Operation(summary = "查询指定知识库下当前登录主体可见的文档列表")
    @SaCheckPermission("ai:rag:read")
    @GetMapping("/kbs/{kbId}/documents")
    public ApiResponse<List<RagService.RagDocumentView>> listDocuments(@PathVariable Long kbId) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        return ApiResponse.ok(ragService.listVisibleDocuments(subject, kbId));
    }

    @Operation(summary = "入库纯文本或 Markdown 文档并自动切片向量化")
    @SaCheckPermission("ai:rag:write")
    @PostMapping("/kbs/{kbId}/documents/text")
    public ApiResponse<RagService.RagDocumentView> ingestText(
            @PathVariable Long kbId,
            @Valid @RequestBody IngestTextPayload payload) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        RagService.IngestTextCommand cmd = new RagService.IngestTextCommand(
                payload.title(),
                payload.content(),
                payload.sourceType(),
                payload.visibilityScope(),
                payload.departmentId(),
                payload.allowedRoles()
        );
        return ApiResponse.ok(ragService.ingestTextDocument(subject, kbId, cmd));
    }

    @Operation(summary = "上传文件（支持 .txt/.md/.html/.csv/.json/.pdf/.docx/.xlsx/.pptx）解析并向量化入库")
    @SaCheckPermission("ai:rag:write")
    @PostMapping(value = "/kbs/{kbId}/documents/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<RagService.RagDocumentView> uploadDocument(
            @PathVariable Long kbId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "title", required = false) String title,
            @RequestParam(value = "visibilityScope", required = false) String visibilityScope,
            @RequestParam(value = "departmentId", required = false) Long departmentId,
            @RequestParam(value = "allowedRoles", required = false) String allowedRoles) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        return ApiResponse.ok(ragService.ingestFileDocument(
                subject, kbId, file, title, visibilityScope, departmentId, allowedRoles));
    }

    @Operation(summary = "逻辑删除指定文档及其关联向量切片")
    @SaCheckPermission("ai:rag:write")
    @DeleteMapping("/documents/{docId}")
    public ApiResponse<Void> deleteDocument(@PathVariable Long docId) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        ragService.deleteDocument(subject, docId);
        return ApiResponse.ok();
    }

    @Operation(summary = "查询指定文档下的全部向量切片列表")
    @SaCheckPermission("ai:rag:read")
    @GetMapping("/documents/{docId}/chunks")
    public ApiResponse<List<RagService.RagChunkView>> listDocumentChunks(@PathVariable Long docId) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        return ApiResponse.ok(ragService.listDocumentChunks(subject, docId));
    }

    @Operation(summary = "编辑单条向量切片正文并自动重新向量化入库")
    @SaCheckPermission("ai:rag:write")
    @PutMapping("/chunks/{chunkId}")
    public ApiResponse<RagService.RagChunkView> updateChunk(
            @PathVariable Long chunkId,
            @Valid @RequestBody UpdateChunkPayload payload) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        return ApiResponse.ok(ragService.updateChunk(subject, chunkId, payload.content()));
    }

    @Operation(summary = "逻辑删除单条向量切片并刷新计数")
    @SaCheckPermission("ai:rag:write")
    @DeleteMapping("/chunks/{chunkId}")
    public ApiResponse<Void> deleteChunk(@PathVariable Long chunkId) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        ragService.deleteChunk(subject, chunkId);
        return ApiResponse.ok();
    }

    @Operation(summary = "执行权限感知向量相似度检索（自动过滤未授权部门/角色/私有/跨租户切片）")
    @SaCheckPermission("ai:rag:read")
    @PostMapping("/search")
    public ApiResponse<RagService.RagSearchResponse> search(@Valid @RequestBody SearchPayload payload) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        RagService.RagSearchRequest req = new RagService.RagSearchRequest(
                payload.query(), payload.kbIds(), payload.topK());
        return ApiResponse.ok(ragService.search(subject, req));
    }

    @Operation(summary = "执行权限感知带引用溯源的知识库问答（全链路经过 AI 护栏与不可篡改审计）")
    @SaCheckPermission("ai:rag:read")
    @PostMapping("/query")
    public ApiResponse<RagService.RagQueryResponse> query(@RequestBody QueryPayload payload) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        String resolvedQuestion = (payload.question() != null && !payload.question().isBlank())
                ? payload.question() : payload.query();
        RagService.RagQueryRequest req = new RagService.RagQueryRequest(
                resolvedQuestion,
                payload.kbIds(),
                payload.topK(),
                payload.providerCode(),
                payload.modelName(),
                payload.temperature(),
                payload.maxTokens()
        );
        return ApiResponse.ok(ragService.query(subject, req));
    }

    @Operation(summary = "执行权限感知 SSE 流式知识库问答（先推 citations 再流式推 delta 与 done）")
    @SaCheckPermission("ai:rag:read")
    @PostMapping(value = "/query/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE + ";charset=UTF-8")
    public SseEmitter queryStream(@RequestBody QueryPayload payload) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        String resolvedQuestion = (payload.question() != null && !payload.question().isBlank())
                ? payload.question() : payload.query();
        RagService.RagQueryRequest req = new RagService.RagQueryRequest(
                resolvedQuestion,
                payload.kbIds(),
                payload.topK(),
                payload.providerCode(),
                payload.modelName(),
                payload.temperature(),
                payload.maxTokens()
        );
        return ragService.queryStream(subject, req);
    }

    public record CreateKnowledgeBasePayload(
            @NotBlank(message = "kbCode 不能为空") String kbCode,
            @NotBlank(message = "kbName 不能为空") String kbName,
            String description,
            Long departmentId,
            String visibilityScope,
            String allowedRoles,
            Integer chunkSize,
            Integer chunkOverlap,
            String status
    ) {
    }

    public record UpdateKnowledgeBasePayload(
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

    public record IngestTextPayload(
            @NotBlank(message = "title 不能为空") String title,
            @NotBlank(message = "content 不能为空") String content,
            String sourceType,
            String visibilityScope,
            Long departmentId,
            String allowedRoles
    ) {
    }

    public record SearchPayload(
            @NotBlank(message = "query 不能为空") String query,
            List<Long> kbIds,
            Integer topK
    ) {
    }

    public record QueryPayload(
            String question,
            String query,
            List<Long> kbIds,
            Integer topK,
            String providerCode,
            String modelName,
            Double temperature,
            Integer maxTokens
    ) {
    }

    public record UpdateChunkPayload(
            @NotBlank(message = "content 切片正文不能为空") String content
    ) {
    }
}
