package com.bootfather.server;

import com.bootfather.core.ai.mcp.seam.DefaultHighRiskToolApprovalSeam;
import com.bootfather.core.ai.mcp.seam.HighRiskToolApprovalSeam;
import com.bootfather.core.framework.config.BrandProperties;
import com.bootfather.module.aibridge.service.AiBridgeService;
import com.bootfather.module.aibridge.web.AiBridgeController;
import com.bootfather.module.chatbi.service.ChatBiService;
import com.bootfather.module.chatbi.web.ChatBiController;
import com.bootfather.module.pay.service.PayCenterService;
import com.bootfather.module.pay.web.PayCenterController;
import com.bootfather.module.pay.web.PayWebhookController;
import com.bootfather.module.social.service.SocialSsoService;
import com.bootfather.module.social.web.SocialSsoController;
import com.bootfather.module.workflow.adapter.WorkflowHighRiskToolApprovalAdapter;
import com.bootfather.module.workflow.service.ApprovalWorkflowService;
import com.bootfather.module.workflow.web.ApprovalWorkflowController;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Stage 8 可逆插件装配验证测试（关闭全部 5 个可选业务扩展模块开关）。
 *
 * <p>验证所有插件控制器与领域服务零残留卸载、{@link HighRiskToolApprovalSeam} 无缝退回默认实现，
 * 且核心服务与公开探针接口 100% 正常启动响应。</p>
 */
@SpringBootTest(properties = {
        "bootfather.plugins.ai-bridge.enabled=false",
        "bootfather.plugins.pay.enabled=false",
        "bootfather.plugins.social-sso.enabled=false",
        "bootfather.plugins.chatbi.enabled=false",
        "bootfather.plugins.workflow.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("mysql")
class PluginsDisabledReversibleTest {

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private HighRiskToolApprovalSeam highRiskToolApprovalSeam;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private BrandProperties brandProperties;

    @Test
    @DisplayName("With all 5 plugins disabled, zero plugin beans exist, approval seam falls back, and core endpoints return 200")
    void allPluginsDisabledCleanFallbackAndBoot() throws Exception {
        // Zero optional plugin service or controller beans may be registered
        assertThat(applicationContext.getBeansOfType(AiBridgeService.class)).isEmpty();
        assertThat(applicationContext.getBeansOfType(AiBridgeController.class)).isEmpty();

        assertThat(applicationContext.getBeansOfType(PayCenterService.class)).isEmpty();
        assertThat(applicationContext.getBeansOfType(PayCenterController.class)).isEmpty();
        assertThat(applicationContext.getBeansOfType(PayWebhookController.class)).isEmpty();

        assertThat(applicationContext.getBeansOfType(SocialSsoService.class)).isEmpty();
        assertThat(applicationContext.getBeansOfType(SocialSsoController.class)).isEmpty();

        assertThat(applicationContext.getBeansOfType(ChatBiService.class)).isEmpty();
        assertThat(applicationContext.getBeansOfType(ChatBiController.class)).isEmpty();

        assertThat(applicationContext.getBeansOfType(ApprovalWorkflowService.class)).isEmpty();
        assertThat(applicationContext.getBeansOfType(ApprovalWorkflowController.class)).isEmpty();
        assertThat(applicationContext.getBeansOfType(WorkflowHighRiskToolApprovalAdapter.class)).isEmpty();

        // HighRiskToolApprovalSeam must seamlessly fall back to DefaultHighRiskToolApprovalSeam
        assertThat(highRiskToolApprovalSeam).isInstanceOf(DefaultHighRiskToolApprovalSeam.class);

        // Core health and public meta endpoints must still return HTTP 200 cleanly
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        mockMvc.perform(get("/api/v1/public/meta"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"))
                .andExpect(jsonPath("$.data.brandName").value(brandProperties.getName()))
                .andExpect(jsonPath("$.data.telemetryEnabled").value(false));
    }
}
