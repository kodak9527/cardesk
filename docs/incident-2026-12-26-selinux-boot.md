# 车机主系统启动异常事故记录（2026-12-26）

## 1. 基本信息

- 车型/车机：哪吒 L，`HZEP32`，Android 11，`msmnile_gvmq`（8155 虚拟化平台）
- 系统结构：车机带 A/B 双系统；主系统（A）为日常使用系统，备份系统（B）为原厂备份系统
- 事故时间：2026-12-26 11:00～11:05 CST
- 当前状态：主系统 A 无法进入（重启后黑屏/背光不亮，网络与无线 ADB 均不可达）；备份系统 B 可正常进入，且保持原厂系统文件未被修改
- 直接触发操作：替换主系统 A 的 SELinux 预编译策略 `/vendor/etc/selinux/precompiled_sepolicy`，并执行 `adb reboot`

## 2. 本次操作流水

1. 排查高德性能问题时发现系统 `logd` 约占 35% CPU，SELinux permissive 模式下有大量 `avc: denied` 审计日志（`audit_lost` 达 25 万+），主要来源为：
   - `su`（车控工作台拉起的 root 引擎/EasyTier/工具链）
   - `untrusted_app_25`（高德 AutoLite targetSdk 23 读写自身缓存）
   - `shell`（定位种子脚本读取原厂 launcher 缓存）
   - `hozondebug` 等
2. 生成 `C:\Users\80716\AppData\Local\Temp\neta_audit_tuning.cil`（6285 字节，102 条 `dontaudit` 规则，不新增 allow 权限），使用车机 `/system/bin/secilc` 与现有 CIL 源文件编译：
   - 输出：`/data/local/tmp/sepol_test/precompiled_sepolicy`
   - 大小：771277 字节
   - MD5：`1b0def63ccd91c88a4b61fe755c3b9b7`
3. 通过 `dd if=<policy> of=/sys/fs/selinux/load bs=<size> count=1` 热加载策略：
   - 11:03:10 加载原厂策略备份时，`system_server` 出现 `DeadSystemException`，Zygote/系统框架重启一次，随后自行恢复
   - 11:03:15 加载补丁策略成功；短时采样显示高频 `avc: denied` 明显减少，`logd` 退出 Top 10
4. 修改 `/system/etc/cis_dump_data_to_log.sh`：
   - 将 `log -p e -t FIX "cis_data run file size:$SIZE"` 改为 `log -p i ...`
   - 在 while 循环末尾增加 `sleep 2`
   - 原文件大小 1097 字节，MD5 `fc89e7a6392ddbd051665328722cec60`；修改后 1106 字节
   - 该脚本为原厂 CIS 调试日志脚本，不属于启动关键文件
5. 将补丁策略写入主系统 A 的 `/vendor/etc/selinux/precompiled_sepolicy`（主系统中 `/vendor`、`/system` 为 overlay，upperdir 位于 `/mnt/scratch/overlay/vendor/upper`、`/mnt/scratch/overlay/system/upper`）
6. 约 11:05 执行 `adb reboot`，之后主系统 A 未再上线：ping 10.0.0.2 超时，ADB 离线，用户反馈屏幕黑屏/背光不亮
7. 用户通过恢复模式切换到备份系统 B；在 B 中完成检查：
   - B 的 `/vendor/etc/selinux/precompiled_sepolicy` MD5 为 `109f63b1e9d72a7a2e3a98dbb35247a0`（原厂）
   - B 的 `/system/etc/cis_dump_data_to_log.sh` MD5 为 `fc89e7a6392ddbd051665328722cec60`（原版）
   - B 未挂载主系统的 `/mnt/scratch` overlay，无法从 B 直接访问 A 的 overlay 文件
   - 已清理共享 `/data/local/tmp` 内的补丁测试产物，仅保留原策略备份
8. 用户在 B 系统尝试开启有线 ADB，但 PC 未枚举到任何 Android/ADB/Qualcomm/MTP 设备，`adb devices` 为空，USB 恢复通道未建立
9. 恢复模式仅提供“恢复出厂设置”，没有“修复/重装主系统”选项

## 3. 影响范围

- 主系统 A 无法启动/显示，不能正常使用
- 备份系统 B 可正常启动；B 的 `/system`、`/vendor`、启动配置未被本次操作修改
- 用户数据分区 `/data` 尚未被清除；恢复出厂设置会清空 `/data`
- 主系统 A 的 overlay 修改（不仅本次 SELinux 策略/CIS 脚本，还包括此前的高德全屏/日夜/音频补丁、定位桥接器、种子 init 服务、Amap high 包等）可能在重刷/恢复出厂后丢失
- 未修改硬件、未刷写底层分区、未主动清空数据；B 系统目前为原厂干净状态

## 4. 备份与关键文件

### PC 端备份（建议优先保留）

- 原厂主系统预编译策略：`C:\Users\80716\AppData\Local\Temp\opencode\sepol-backup\precompiled_sepolicy.orig`
  - 大小 792535 字节，MD5 `109f63b1e9d72a7a2e3a98dbb35247a0`（与备份系统当前策略一致）
- 原厂 CIS 脚本：`C:\Users\80716\AppData\Local\Temp\opencode\sepol-backup\cis_dump_data_to_log.sh.orig`
  - MD5 `fc89e7a6392ddbd051665328722cec60`
- 修改后的 CIS 脚本：`C:\Users\80716\AppData\Local\Temp\opencode\sepol-backup\cis_dump_data_to_log.sh.new`
- 审计去噪 CIL 源文件：`C:\Users\80716\AppData\Local\Temp\neta_audit_tuning.cil`
- 之前的修改包备份：
  - `C:\Users\80716\AppData\Local\Temp\opencode\smali\amap-high-signed.apk`（高德强制 high 档包）
  - `C:\Users\80716\AppData\Local\Temp\opencode\smali\amap-dn2-signed.apk`（高德音频/全屏/日夜补丁包）
  - `C:\Users\80716\AppData\Local\Temp\opencode\smali\amap-base.apk` / `amap-patched-signed.apk` 等基础包
  - `C:\Users\80716\AppData\Local\Temp\opencode\bridge\`（定位桥接器源码与构建产物）

### 车机共享 `/data` 中保留

- `/data/local/tmp/sepol_test/precompiled_sepolicy.orig`
  - 792535 字节，MD5 `109f63b1e9d72a7a2e3a98dbb35247a0`
- 补丁策略、测试编译产物和 `neta_audit_tuning.cil` 已删除

## 5. 恢复方案

### 方案 A：售后/4S 官方刷机或恢复主系统（推荐）

将本记录和第 4 节原厂备份交给售后，请其用官方固件/工程工具修复主系统 A（或重刷系统）。这是最稳妥、最可能彻底恢复的路径；先备份 `/data` 中重要数据。售后重刷通常会清除用户数据，建议先确认。

### 方案 B：主系统恢复 shell / 工程口可访问时手动回滚

如果后续能进入主系统 A 的 recovery/工程 shell（能读写主系统 overlay 或 `/vendor`）：

```bash
cp /data/local/tmp/sepol_test/precompiled_sepolicy.orig /vendor/etc/selinux/precompiled_sepolicy
chmod 644 /vendor/etc/selinux/precompiled_sepolicy
restorecon /vendor/etc/selinux/precompiled_sepolicy 2>/dev/null
sync
reboot
```

如果 `/data` 被清空或备份丢失，可先通过 PC 将原厂备份推入车机：

```bash
adb push precompiled_sepolicy.orig /data/local/tmp/sepol_test/precompiled_sepolicy.orig
adb shell "cp /data/local/tmp/sepol_test/precompiled_sepolicy.orig /vendor/etc/selinux/precompiled_sepolicy; chmod 644 /vendor/etc/selinux/precompiled_sepolicy; sync; reboot"
```

如需同时恢复 CIS 原脚本，将 `cis_dump_data_to_log.sh.orig` 推回 `/system/etc/cis_dump_data_to_log.sh`（644 权限）即可；该脚本非启动关键。

也可以在主系统 overlay 可写时直接删除覆盖文件，使系统回落到原厂文件：

```bash
rm -f /mnt/scratch/overlay/vendor/upper/vendor/etc/selinux/precompiled_sepolicy
rm -f /mnt/scratch/overlay/system/upper/system/etc/cis_dump_data_to_log.sh
sync
reboot
```

注意：当前从备份系统 B 无法访问主系统 A 的 `/mnt/scratch` overlay，上述操作只能在主系统恢复 shell/工程环境中执行。

### 方案 C：恢复模式“恢复出厂设置”（最后手段）

1. 先在备份系统 B 中备份重要数据到 U 盘或云端（账号、通讯录、离线地图、车控工作台/EasyTier 配置等）；恢复出厂很可能清空 `/data`
2. 保持车辆上电/充电，不要中途断电
3. 按恢复模式提示执行“恢复出厂设置”
4. 风险：恢复出厂不保证一定清除主系统 A 的 overlay；若重启后仍进不了主系统，只能回到方案 A 售后重刷

### 方案 D：USB ADB（仅在可用时）

当前在备份系统 B 中 PC 未枚举到车机 USB 设备，`adb devices` 为空；即使后续 USB ADB 可用，B 系统也看不到 A 的 overlay，无法直接在 B 中修复 A，只能用于只读排查或辅助备份。不要修改 B 的 `/system`、`/vendor`。

## 6. 根因与教训

- 补丁策略虽在运行中编译/加载成功，但替换了启动关键文件 `/vendor/etc/selinux/precompiled_sepolicy`，未经过主系统冷启动验证；重启后主系统无法启动
- 热加载策略还曾导致 `system_server`/Zygote 重启一次
- 不应在每日使用的车机上直接替换 SELinux 预编译策略等启动关键文件；如需性能/审计治理，应只做应用层、非启动关键路径修改，并在具备可控回滚与独立测试机的前提下验证
- 备份系统 B 当前保持原厂状态，所有恢复操作不应修改 B 的 `/system`、`/vendor`、启动配置

## 7. 当前待办

1. 备份 B 系统中仍可访问的用户数据
2. 决策：优先联系售后官方刷机（方案 A）；若售后不可用且接受数据清空风险，再考虑恢复出厂（方案 C）
3. 主系统恢复后，再按需重新应用高德、定位桥接等非启动关键修改，并逐项验证
