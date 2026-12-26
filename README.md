# HotcocoMarket 0.1.1

给 Lophine 26.3 单服使用的玩家市场。依赖 Java 25、HotcocoAPI 0.4.0 和 HotcocoEconomy 0.2.0。玩家用原版客户端就能操作。

**输入 `/hotcoco market` 直接看商品。** 下排左侧点漏斗筛选，右侧点玩家头像打开个人中心。要卖东西，主手拿好物品，在个人中心点上架。个人可以直接寄售，也可以创建商铺和朋友一起经营。店铺共用货架，每个人管理自己的商品、领取自己的收入。

## 0.1.1 界面更新

首页常驻六个入口，中间四行保留 28 个商品位，左右两侧不再放分类按钮。分类、出售方式和排序移入「分类筛选」。寄售、竞拍、账单、取物、商铺与个人资料移入「个人中心」。市场窗口使用单色标题。

从 0.1.0 更新时停服备份，移出旧市场 JAR，放入 0.1.1。保留配置、玩家存档、原数据库及同版本前置。无需迁移数据。

## 服主先做三件事

1. 停服并备份玩家存档、插件配置和数据库。新服将三个正式插件放入 `plugins`。已有两个前置且版本一致的服务器只需添加 `HotcocoMarket-0.1.1.jar`。不要同时装两份同名插件。
2. 开服等控制台显示“玩家市场就绪”。输入 `hotcoco market status` 查看营业状态和税率。如前置启动失败，先检查 `hotcoco api status` 及钱包日志。
3. 进游戏执行 `/hotcoco market admin`，左键点“新单税率”调整经营规则。设置会写入 `plugins/HotcocoMarket/config.yml`。希望手动编辑时，改好后执行 `/hotcoco market reload`。

插件使用 HotcocoAPI 的默认数据库。默认 SQLite 够小服起步，不要求另装 Redis 或 MySQL。已有 MySQL 的服务器也可继续沿用。前置的 Linux 内置数据库是独立选项，使用前请看前置说明。切换数据库不会自动搬运旧数据。生产服请保持玩家存档写入开启。

| 常用入口 | 用处 |
| --- | --- |
| `/hotcoco market` | 市场首页，正中绿宝石有说明 |
| `/hotcoco market help` | 按权限显示交互帮助 |
| `/hotcoco market center` | 打开个人中心 |
| `/hotcoco market sell` | 设置主手物品的数量、整份总价和交易方式 |
| `/hotcoco market shop` | 开店、装修、邀请、管理经营成员 |
| `/hotcoco market pickup` | 领取购买、得标、下架及到期退回的物品 |
| `/hotcoco market admin` | 经营规则、重载、暂停、异常核对入口 |

默认开店 20 金币，改名 5 金币，成交税率 5%。邀请、改简介和换招牌免费。价格、限额、税率及禁售清单均可调整。首页底部海洋之心沿用服务器已有的 `/cd`。没有服务器主菜单也能操作市场。

- [服主与玩家手册](docs/服主说明.md) 讲解玩法、默认规则、权限、调整税率和异常处理。
- [配置示例](src/main/resources/config.yml) 展示全部可调项。
- [开发与测试](docs/开发维护.md) 指明代码入口、构建方法、数据库边界及验收范围。

## 构建

使用 JDK 25。将两个前置的开发包 `HotcocoAPI-0.4.0-sdk.jar` 和 `HotcocoEconomy-0.2.0-sdk.jar` 放到项目根目录的 `libs`。在 Windows 上运行 `.\gradlew.bat clean build`，Linux 上运行 `./gradlew clean build`。服务端文件位于 `build/libs/HotcocoMarket-0.1.1.jar`。仓库不存放前置二进制包、服务器或玩家数据。
