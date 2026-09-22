# 本地虚拟设备标识

本模块生成并保存虚拟标识，不收集、下载或复用真实用户的号码库，也不声称生成的
IMEI/TAC、序列号或 OAID 经过运营商、设备厂商认证。机型目录、附加固件模板和 SIM
配置的接入规则见下文。

## 生成与存储

`DeviceIdentifierGenerator` 提供：

- Android ID：非全零的 16 位十六进制字符串。
- MAC：六字节、本地管理、单播地址，避开系统占位地址。
- IMEI：14 位数字加 Luhn 校验位；默认使用本地合成前缀，不代表真实 TAC 分配。
  `imei(String tac)` 为后续有来源、经过核验的八位 TAC 数据预留入口。
- 序列号：12 位大写字母/数字字符串，不绑定尚未核实的厂商编码规则。
- OAID：UUID；适配 32 位十六进制的厂商读取结果时移除连字符，身份值仍相同。

随机生成使用 `SecureRandom`（OAID 使用 `UUID.randomUUID()`）。完整档案仍按既有的
用户代次和应用覆盖规则保存到 SharedPreferences：未设置独立档案的应用继承用户档案；
应用随机化后保存自己的完整档案。有效的已有标识予以保留，缺失或格式错误的旧字段
按档案确定性补全，不在每次读取或界面恢复时重新随机。

应用启动时固定一份档案快照，Build、已接入的服务接口和 OAID 读取使用该快照。
保存新档案后须重启目标应用进程生效，不强制停止正在运行的应用，不清除应用数据。
自定义弹窗和设备设置页使用同一个完整档案 Saver；单独编辑型号或 Android ID 不会
顺带重新生成其他实例标识。

## 机型目录、模板和基础模式

- `Bcore/src/main/assets/device-catalog/android-devices-catalog.json` 是用户提供目录的机械压缩副本，
  保留全部 23,727 条原始记录及规格字段，其中 13,971 条是手机。运行时只展示手机，
  合并完全相同的候选标识，支持厂商/品牌/型号/设备代号搜索和排除已知 ABI 不兼容项。
  ABI 未知的旧模板仍保留，但不标记为已验证兼容。SDK 列表仅作为观测资料显示，不当作完整固件历史。
- 原来 Java 数组中的 12 组字段完整迁移至 `build-templates.json`。按厂商、品牌和设备代号
  的组合匹配，匹配后整套使用模板字段，不用商品名称覆盖模板中的系统型号。
  不能匹配的模板作为附加候选保留；主目录加载失败时也可回退到这些模板。
  这些仍是“未经真机核验的旧模板”，不是认证设备数据。
- 没有模板的候选明确标为“基础信息模拟”，选择确认前显示限制。仅修改厂商、品牌、
  型号显示值和 device；缺失的 product/fingerprint 不拼接、不套用其他预设，而是明确
  不模拟，Java 与 native 读取均保留宿主值。因此不保证完整固件一致性；硬件和 SDK 不改变。
  自定义厂商/型号同样进入基础模式。
- 从目录选择机型不改变五类实例标识或 SIM。编辑页的“仅随机五类标识”不改变机型/SIM；
  目录的“从当前结果随机选一个”只选择机型。原应用菜单的随机身份快捷操作仍更换机型及
  五类标识，但保留 SIM；该快捷操作默认只从带模板的候选中选择。

设备设置页和单应用自定义弹窗均提供目录入口、字段模式说明和 SIM 编辑器。
完整草稿保存 catalogId、buildMode 和 SIM JSON；旋转/恢复草稿不重新生成标识。
旧档案没有新字段时继续保留原字段，SIM 默认关闭，不强制切换旧机型。

后续更新目录可运行 `scripts/import-device-catalog.ps1 -Source <目录文件>`，这只是数据导入，
不会调用 Android 构建或测试。`source.json` 记录原文件 SHA-256、记录数和来源说明。
目录来源许可尚未独立确认，正式再分发前需确认授权。

## SIM 档案

`SimProfile` 与机型字段、五类标识分开编辑，按原用户代次/应用覆盖关系保存。开启后支持：

- 无卡、单卡、双卡；卡槽与正整数虚拟订阅 ID 一一对应。
- 每卡的归属 ISO 国家代码、国际电话区号、MCC/MNC（保留前导零）、运营商名称。
- 当前网络运营商与漫游状态。非漫游时跟随归属运营商；漫游时可以另选访问网络。
- 可选国际格式手机号；留空表示号码不可用，不自动生成可能属于真人的手机号。
- 由独立随机种子稳定派生的虚拟 IMSI 与 ICCID。IMSI 跟随所选 MCC/MNC；ICCID 使用
  89/国家代码/合成 issuer 99 前缀及校验位，不代表运营商真实分配的卡号。
- 默认通话、数据、短信订阅；必须指向有效虚拟卡。无卡时列表为空，默认订阅为 -1。

初始运营商选项覆盖中国大陆三家运营商、香港、台湾、美国、英国、日本的部分运营商，
不是完整全球运营商数据库。SIM 身份随机化独立于设备标识随机化；号码不会随之变化。
当前档案描述 pSIM；“支持 eSIM”原有开关不等于安装/激活 eSIM 订阅。

接入 ISub 的订阅列表/数量/默认项/卡槽映射/号码，以及 ITelephony 和两个 IPhoneSubInfo
路径的手机号、IMSI、ICCID、国家/运营商和 SIM 状态查询；订阅对象从虚拟数据创建，不复制
宿主卡对象。支持 `SubscriptionInfo.Builder` 和 Android 12 兼容构造路径。
开启模拟时，订阅写操作拒绝转发到真实系统，修改只能通过 NexBox 的草稿保存。

native 层对 `gsm.sim.operator.*`、`gsm.operator.*`、`gsm.sim.state` 和多卡配置增加进程内
属性覆盖，接入 `__system_property_get` 和现代 `__system_property_read_callback`，不写真实
系统属性。应用启动时清理本进程的 SubscriptionManager 查询缓存，所有已接入查询使用
同一启动快照，保存后仍须重启目标应用。

虚拟 SIM 不连接基带，不改变网络出口、IP、真实位置或短信服务。服务状态保持未注册，
网络制式为未知，不暴露与虚拟运营商矛盾的宿主基站列表。未覆盖的 OEM 私有接口、异步
电话状态回调、直接 Binder 调用及不存在的系统属性等仍需分别适配；并非完整调制解调器虚拟化。

## 已接入的读取路径

| 标识 | 代码覆盖的路径 |
| --- | --- |
| Android ID | Settings Provider 的 `GET_secure/android_id`；secure 表查询中可识别的 android_id 行、直接 URI 和精确 name 条件 |
| IMEI | ITelephony，以及缓存和 ServiceManager 两种 IPhoneSubInfo 接口的设备 ID/IMEI 方法；明确传入的非零槽位从主 IMEI 稳定派生，不创建 SIM 卡或订阅 |
| MAC | Wi-Fi `getConnectionInfo` 和 `getFactoryMacAddresses`；保留既有 BSSID/SSID 网络遮罩，不把 AP 地址当作设备 MAC |
| 序列号 | Build.SERIAL、设备标识服务 `getSerial/getSerialForPackage`，既有 native 属性钩子的 `ro.serialno/ro.boot.serialno` |
| OAID | 已存在的 Vivo、Meizu、Nubia Provider；Huawei/uodis、Samsung、HeyTap 的已知 Binder 接口 |

OAID 仅替换厂商接口原本成功返回的非全零 UUID/32-hex 值。空值、全零值、错误、
广告跟踪限制标志、未知编码和未知协议均保留；不伪造缺失的 OEM 服务、授权或支持状态。
HeyTap 只处理 `OUID` 类型，不改调用包名/签名参数，也不把 VAID/AAID 当成 OAID。
Huawei/uodis 的广告跟踪限制查询仍由原服务处理。

OAID 接口名称、URI、字段和事务顺序参考以下公开协议资料，未引入 SDK 依赖：

- <https://github.com/gzu-liyujiang/Android_CN_OAID/tree/master/aidl>
- <https://github.com/gzu-liyujiang/Android_CN_OAID/tree/master/library/src/main/java/com/github/gzuliyujiang/oaid/impl>

## 边界和后续资料

这不是完整硬件虚拟化。未覆盖的厂商 OAID SDK/接口、未知查询形式、直接 Binder 事务、
`NetworkInterface`/内核网络接口、其他返回 Wi-Fi 信息的通道及 native 属性读取变体，
不能据此声称已经改写。特别是部分厂商的本地反射式 OAID SDK 不走上述服务接口。
GMS Advertising ID 与 OAID 不同，本次不替换前者。

IMEI 与机型的真实 TAC 对应、厂商序列号规则、固件指纹及硬件参数一致性，仍需后续
可靠来源的数据。本次没有新增构建产物、第三方二进制依赖或真实标识数据文件。

以上说明的是代码接入范围，不是真机兼容性验证结论。宿主目录与档案生成检查保留在 NexBox，
分身内多入口读值、保存重启、SIM 与跨用户对照由独立 NexProbe 承担，分工见 [测试策略](testing.md)。
