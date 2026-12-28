# HotcocoMarket 0.3.0

适用于 Lophine 26.3、Java 25、HotcocoAPI 0.6.0 与 HotcocoEconomy 0.2.0。支持 Folia 调度，使用 HotcocoAPI 配置的 SQLite 或 MySQL。输入 **`/market`** 或 **`/hotcoco market`** 进入玩家市场。原版客户端可以直接使用。

## 升级前先看

- 停服并备份数据库、插件目录和玩家存档。更换市场和 HotcocoAPI，保留经济插件 0.2.0。每种插件只装一个正式 JAR，保留旧配置和数据库。不要在同一套数据上同时运行多个市场实例。
- **上架、重新上架和延期每次都收费**。初始各 1.00 金币。旧服缺少新配置时同样生效。普通商品和收购默认有效 7 天。拍卖统一 1 小时，服主只能选择 1 或 2 小时。开服后用 `/market admin` 检查经营规则。
- 新增收购资金托管。成交、退款和背包交接使用独立流水。**新订单写入后请勿直接换回旧版**，旧版无法识别收购样品和未结算款项。回滚需同时恢复升级前的数据库和玩家存档。
- 单人店铺自动展示个人在售，与仍在锁定的合作商铺分开。收货仍使用市场领取箱，不依赖邮箱插件。

## 常用操作

| 入口 | 用途 |
| --- | --- |
| `/market` | 左下方的交易类型按钮依次切换一口价、限时拍卖、定点收购和店铺目录 |
| `/market sell` | 主手拿好商品或收购样品，设置模式、整份总价和数量 |
| `/market mine` | 查看自己的三类交易，改价、延期和下架 |
| `/market auction`、`/market requests`、`/market shops` | 直接进入拍卖、收购、其他玩家店铺目录 |
| `/market center`、`/market pickup` | 查看账单与钱包概览，领取原物或付费重新上架 |
| `/market help` | 查看按权限显示的交互帮助 |

[服主与玩家手册](docs/服主说明.md) · [默认配置](src/main/resources/config.yml) · [开发维护与验收](docs/开发维护.md)

## 构建

使用 JDK 25，把 `HotcocoAPI-0.6.0-sdk.jar` 和 `HotcocoEconomy-0.2.0-sdk.jar` 放入本项目 `libs`。Windows 运行 `.\gradlew.bat clean build`，其他平台运行 `./gradlew clean build`。输出位于 `build/libs/HotcocoMarket-0.3.0.jar`。前置、服务器、测试账号和正式安装包不提交到源码仓库。
