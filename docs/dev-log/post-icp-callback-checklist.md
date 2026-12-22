# 域名 ICP 备案放行后公网回调实测验收清单（Post-ICP Callback Verification Checklist）

> **背景**：截至 `BootFather Core v1.2.8`，所有大模型、向量检索、Dify Cloud、阿里云百炼托管智能体、自建 RAGFlow v0.21.1、阿里云 OSS、腾讯云 COS、达梦 DM8 真机、人大金仓 KingbaseES V9R1 真机、微信支付 APIv3 下单、支付宝 RSA2 下单、Stripe 测试模式、企微机器人与钉钉/飞书 OAuth2 预检均已 100% 真机验证通过。
> 以下 **2 类依赖公网 HTTPS 回调域名的真实闭环**适用于开发者在自有公网域名（或 `https://bootfather.com` / `https://demo.bootfather.com`）部署后逐项打卡验证。

---

## 一、 聚合支付公网异步 Webhook 回调真机验收

前提：在 `demo.bootfather.com` 或独立预发环境开启 `bootfather.plugins.pay.enabled=true`，通过环境变量注入真实/沙箱凭据（严禁写入 Git）。

| # | 渠道 | 回调公网地址 | 验收动作 | 预期通过标准 |
| :-: | :--- | :--- | :--- | :--- |
| 1 | **微信支付 APIv3** | `POST https://demo.bootfather.com/api/v1/pay/webhooks/wechat` | 使用微信真实扫一扫支付 ¥0.01 测试单 | 1. 收到微信异步通知，平台公钥验签 + AEAD_AES_256_GCM 解密成功；<br>2. `bf_pay_order.status` 自动从 `PENDING` 转为 `PAID`；<br>3. `bf_pay_webhook_event` 落库幂等记录，重复推送返回 200 且不重复入账；<br>4. 随后调用原路退款 `POST /api/v1/plugins/pay/orders/{orderNo}/refund` 核验资金秒退。 |
| 2 | **支付宝 RSA2** | `POST https://demo.bootfather.com/api/v1/pay/webhooks/alipay` | 在支付宝沙箱 App（或正式商户小额测试）完成支付 | 1. 支付宝异步表单回调到达，RSA2 公钥验签通过；<br>2. 订单状态自动流转 `PAID`，`bf_pay_webhook_event` 记录完整；<br>3. 重放相同 `notify_id` 触发幂等防重。 |
| 3 | **Stripe Webhook** | `POST https://demo.bootfather.com/api/v1/pay/webhooks/stripe` | 在 Stripe Dashboard Test Mode 配置该 Endpoint 并触发 `checkout.session.completed` | 1. `Stripe-Signature` HMAC-SHA256 签名与时间戳窗口校验通过；<br>2. 订单状态更新为 `PAID` 并可重复安全重放。 |

---

## 二、 钉钉 / 飞书企业 SSO 真实浏览器扫码回调验收

前提：在钉钉开放平台与飞书开放平台应用后台将回调域名白名单添加为 `https://demo.bootfather.com/api/v1/plugins/social/callback/{provider}`（或前端中转页 `/auth/social/callback`）。

| # | 平台 | 开放平台配置位置 | 验收动作 | 预期通过标准 |
| :-: | :--- | :--- | :--- | :--- |
| 1 | **钉钉 OAuth2 (v1.0)** | 钉钉开放平台 -> 应用 -> 安全设置 -> 重定向 URL | 浏览器点击「钉钉扫码登录」跳转 `login.dingtalk.com`，手机钉钉扫码授权回跳 | 1. 校验防 CSRF `state` 一次性令牌通过；<br>2. 服务端拿 `authCode` 换取 `accessToken` 与 `/v1.0/contact/users/me` 真实身份；<br>3. 写入 `bf_social_binding` 并下发 Sa-Token 登录态进入控制台。 |
| 2 | **飞书 OAuth2 (v2/v1)** | 飞书开放平台 -> 安全设置 -> 重定向 URL | 浏览器点击「飞书扫码登录」跳转 `accounts.feishu.cn`，手机飞书扫码授权回跳 | 1. `state` 校验通过；<br>2. 成功换取 `user_access_token` 与真实 `open_id` / `union_id`；<br>3. 首次自动绑定或关联企业账号，成功登录控制台。 |

---

## 三、 验收完成后的安全收尾检查

- [ ] 确认测试期产生的 ¥0.01 微信支付真实订单已全部原路退款；
- [ ] 确认生产演示站 `demo.bootfather.com` 不留存生产支付商户密钥，演示模式保持受控只读/沙箱配置；
- [ ] 将实际验收日志归档至 `docs/dev-log/`。
