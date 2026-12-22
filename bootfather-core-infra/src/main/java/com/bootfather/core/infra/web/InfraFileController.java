package com.bootfather.core.infra.web;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.core.framework.api.PageQuery;
import com.bootfather.core.framework.api.PageResult;
import com.bootfather.core.infra.service.InfraFileService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

/**
 * 对象存储文件上传、分页检索、流式下载、在线预览与删除 REST 接口。
 */
@Tag(name = "Infra Files", description = "对象存储（Local / S3 兼容）文件全生命周期与流式下载/在线预览接口")
@RestController
@RequestMapping("/api/v1/infra/files")
public class InfraFileController {

    /**
     * 仅允许显式安全 MIME 白名单在预览端点使用 {@code Content-Disposition: inline}；
     * {@code .xml}、HTML、SVG 及其他类型一律强制按 {@code attachment} 附件下载，彻底阻断存储型 XSS。
     */
    private static final Set<String> SAFE_INLINE_PREVIEW_MIMES = Set.of(
            "image/png",
            "image/jpeg",
            "image/gif",
            "image/webp",
            "application/pdf",
            "text/plain"
    );

    private final InfraFileService fileService;

    public InfraFileController(InfraFileService fileService) {
        this.fileService = fileService;
    }

    @Operation(summary = "上传文件至对象存储（含安全扩展名白名单校验）")
    @SaCheckPermission("infra:file:write")
    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<InfraFileService.FileRecordSummary> upload(@RequestParam("file") MultipartFile file) {
        return ApiResponse.ok(fileService.upload(file));
    }

    @Operation(summary = "分页查询文件元数据列表")
    @SaCheckPermission("infra:file:read")
    @GetMapping
    public ApiResponse<PageResult<InfraFileService.FileRecordSummary>> pageFiles(@Valid PageQuery query) {
        return ApiResponse.ok(fileService.pageFiles(query));
    }

    @Operation(summary = "按文件记录 ID 流式下载文件（零全量堆内存缓冲）")
    @SaCheckPermission("infra:file:read")
    @GetMapping("/{id}/download")
    public void download(@PathVariable Long id, HttpServletResponse response) throws IOException {
        streamFileToResponse(id, false, response);
    }

    @Operation(summary = "按文件记录 ID 在线流式预览文件（Content-Disposition: inline，适配图片与 PDF）")
    @SaCheckPermission("infra:file:read")
    @GetMapping("/{id}/preview")
    public void preview(@PathVariable Long id, HttpServletResponse response) throws IOException {
        streamFileToResponse(id, true, response);
    }

    @Operation(summary = "删除指定文件记录与底层存储对象")
    @SaCheckPermission("infra:file:write")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> deleteFile(@PathVariable Long id) {
        fileService.deleteFile(id);
        return ApiResponse.ok();
    }

    /**
     * 使用 {@link StreamingResponseBody} 直接在当前虚拟线程上向响应流拷贝字节，
     * 既杜绝大文件 {@code byte[]} 堆内存占用，又避免异步派发带来的 MockMvc 时序竞态。
     */
    private void streamFileToResponse(Long id, boolean inline, HttpServletResponse response) throws IOException {
        try (InfraFileService.StreamingFile streamingFile = inline
                ? fileService.preview(id) : fileService.openStream(id)) {
            MediaType mediaType = parseMediaTypeSafely(streamingFile.contentType());
            String baseMime = (mediaType.getType() + "/" + mediaType.getSubtype()).toLowerCase(Locale.ROOT);
            boolean allowInline = inline && SAFE_INLINE_PREVIEW_MIMES.contains(baseMime);
            ContentDisposition disposition = (allowInline ? ContentDisposition.inline() : ContentDisposition.attachment())
                    .filename(streamingFile.originalName(), StandardCharsets.UTF_8)
                    .build();

            response.setContentType(mediaType.toString());
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, disposition.toString());
            response.setHeader("X-Content-Type-Options", "nosniff");
            if (inline) {
                response.setHeader("Content-Security-Policy", "sandbox");
            }
            if (streamingFile.fileSize() != null && streamingFile.fileSize() >= 0L) {
                response.setContentLengthLong(streamingFile.fileSize());
            }
            StreamingResponseBody body = streamingFile.body();
            body.writeTo(response.getOutputStream());
            response.flushBuffer();
        }
    }

    private MediaType parseMediaTypeSafely(String contentType) {
        try {
            return MediaType.parseMediaType(contentType);
        } catch (Exception ignored) {
            return MediaType.APPLICATION_OCTET_STREAM;
        }
    }
}
