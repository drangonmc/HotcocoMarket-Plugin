# HotcocoMarket 0.2.0

在 Lophine 26.3 上用原版客户端完成个人寄售、一口价购买、竞拍和领取。输入 `/market` 直接看商品，`/hotcoco market` 继续可用。

## 安装或升级

使用 Java 25、HotcocoAPI 0.5.0 和 HotcocoEconomy 0.2.0。完整停服并备份数据库、玩家存档和配置。在 `plugins` 里只保留这两个前置和本插件各一个版本。保留原数据库和配置目录，勿用服务器热重载替换 JAR。开服等“玩家市场就绪”，然后用 `market status` 检查。

商铺和合作经营暂时关闭，保留历史记录。所有新商品按个人上架，收入归上架人。未开放收购，未接入邮箱，领取仍在市场内。

## 快速开始

| 目标 | 操作 |
| --- | --- |
| 找商品 | 上排左侧漏斗打开九宫格，可连续选择分类、出售方式与排序，点击同一位置的漏斗或左上箭头应用 |
| 找卖家 | 右键商品看详情，再点击卖家头像。下方箭头回到原商品 |
| 自己卖 | 手持物品，输入 `/market sell`。金锭进入调价，红减绿加，支持小数，最后单独确认上架 |
| 买到后取货 | `/market pickup`。每份请留一个空格 |
| 管理市场 | `/market admin`。点击金锭调整个人交易规则 |
| 查看说明 | `/market help`，或点箱子首页左下角的书 |

- [服主与玩家手册](docs/服主说明.md)
- [默认配置](src/main/resources/config.yml)
- [开发维护与测试](docs/开发维护.md)

## 构建

使用 JDK 25。将两个前置的开发包 `HotcocoAPI-0.5.0-sdk.jar` 和 `HotcocoEconomy-0.2.0-sdk.jar` 放到项目根目录的 `libs`。在 Windows 上运行 `.\gradlew.bat clean build`，Linux 上运行 `./gradlew clean build`。服务端文件位于 `build/libs/HotcocoMarket-0.2.0.jar`。仓库不存放前置二进制包、服务器或玩家数据。
