# 公告与更新配置

构建默认使用空地址。自建构建可用以下 HTTPS 配置，环境变量优先于本机 `local.properties`。

| 用途 | 环境变量 | 本机配置键 |
| --- | --- | --- |
| 公告与更新清单 | `WUWA_NOTICE_ENDPOINT` | `wuwa.notice.endpoint` |
| 公告备用地址 | `WUWA_NOTICE_FALLBACK_ENDPOINT` | `wuwa.notice.fallbackEndpoint` |
| 活跃统计地址 | `WUWA_ANALYTICS_ENDPOINT` | `wuwa.analytics.endpoint` |

Release APK 构建需要主公告地址。Debug 构建可使用空地址。仅配置主公告地址时，活跃统计地址由公告地址的同源 `/api/analytics/active` 派生。

公告与版本更新使用 HTTPS JSON。可以从[示例清单](remote-notice.example.json)开始配置。公告和更新使用独立开关，更新通过 `latest_version_code` 与应用当前 `versionCode` 比较，可设置生效和过期时间。示例地址使用 `example.com`。

请在自己的构建环境保存服务地址和签名材料。提交 Issue 时请使用示例值代替正式配置。
