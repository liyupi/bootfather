package com.bootfather.core.infra.web;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.core.framework.seam.SensitiveWordFilterSeam;
import com.bootfather.core.framework.web.guard.OperationLog;
import com.bootfather.core.infra.service.InfraSensitiveWordService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 全局敏感词 DFA 词库管理与在线合规脱敏测试 REST 接口。
 */
@Tag(name = "Infra Sensitive Words", description = "DFA 敏感词词库维护、热重载与文本合规脱敏/拦截在线测试")
@RestController
@RequestMapping("/api/v1/infra/sensitive-words")
public class InfraSensitiveWordController {

    private final InfraSensitiveWordService sensitiveWordService;

    public InfraSensitiveWordController(InfraSensitiveWordService sensitiveWordService) {
        this.sensitiveWordService = sensitiveWordService;
    }

    @Operation(summary = "查询当前租户敏感词词库列表")
    @SaCheckPermission("infra:sensitive:read")
    @GetMapping
    public ApiResponse<List<InfraSensitiveWordService.SensitiveWordSummary>> listWords(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String actionType) {
        return ApiResponse.ok(sensitiveWordService.listWords(keyword, category, actionType));
    }

    @Operation(summary = "新增敏感词并热更新内存 DFA 字典树")
    @SaCheckPermission("infra:sensitive:write")
    @OperationLog(module = "INFRA_SENSITIVE", action = "CREATE_SENSITIVE_WORD", description = "新增敏感词")
    @PostMapping
    public ApiResponse<InfraSensitiveWordService.SensitiveWordSummary> createWord(
            @Valid @RequestBody CreateSensitiveWordRequest request) {
        return ApiResponse.ok(sensitiveWordService.createWord(new InfraSensitiveWordService.SaveSensitiveWordCommand(
                request.word(), request.category(), request.actionType(),
                request.replacement(), request.status(), request.remark())));
    }

    @Operation(summary = "更新敏感词配置并热更新内存 DFA 字典树")
    @SaCheckPermission("infra:sensitive:write")
    @OperationLog(module = "INFRA_SENSITIVE", action = "UPDATE_SENSITIVE_WORD", description = "更新敏感词")
    @PutMapping("/{id}")
    public ApiResponse<InfraSensitiveWordService.SensitiveWordSummary> updateWord(
            @PathVariable Long id,
            @Valid @RequestBody UpdateSensitiveWordRequest request) {
        return ApiResponse.ok(sensitiveWordService.updateWord(id, new InfraSensitiveWordService.SaveSensitiveWordCommand(
                request.word(), request.category(), request.actionType(),
                request.replacement(), request.status(), request.remark())));
    }

    @Operation(summary = "逻辑删除敏感词并热更新内存 DFA 字典树")
    @SaCheckPermission("infra:sensitive:write")
    @OperationLog(module = "INFRA_SENSITIVE", action = "DELETE_SENSITIVE_WORD", description = "删除敏感词")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> deleteWord(@PathVariable Long id) {
        sensitiveWordService.deleteWord(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "在线测试给定文本的敏感词命中、拦截标志与脱敏替换结果")
    @SaCheckPermission("infra:sensitive:read")
    @PostMapping("/test")
    public ApiResponse<SensitiveWordFilterSeam.SensitiveCheckResult> testText(
            @Valid @RequestBody TestSensitiveTextRequest request) {
        return ApiResponse.ok(sensitiveWordService.inspect(request.text()));
    }

    /**
     * 新增敏感词请求。
     */
    public record CreateSensitiveWordRequest(
            @NotBlank(message = "敏感词内容不能为空") String word,
            String category,
            String actionType,
            String replacement,
            String status,
            String remark
    ) {
    }

    /**
     * 更新敏感词请求。
     */
    public record UpdateSensitiveWordRequest(
            String word,
            String category,
            String actionType,
            String replacement,
            String status,
            String remark
    ) {
    }

    /**
     * 在线敏感词测试请求。
     */
    public record TestSensitiveTextRequest(
            @NotBlank(message = "待检测文本不能为空") String text
    ) {
    }
}
