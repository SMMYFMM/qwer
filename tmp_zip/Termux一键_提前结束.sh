#!/data/data/com.termux/files/usr/bin/bash
# ============================================================
# Termux 端：提前结束采集（不必等满设定时长）
# 用法: bash Termux一键_提前结束.sh
# 作用: 在车机上生成 STOP 文件 -> 采集脚本立即收尾出报告
#       -> 随后自动调用取报告脚本
# ============================================================

OUTDIR=/sdcard/decode_mon

echo "===== 提前结束采集 ====="

if ! adb devices | grep -q 'device$'; then
  adb connect 10.40.72.188:5555 >/dev/null 2>&1
  sleep 1
fi
if ! adb devices | grep -q 'device$'; then
  echo "[错误] 车机未连接。请先: adb connect 10.40.72.188:5555"
  exit 1
fi

adb shell "touch $OUTDIR/STOP" 2>/dev/null
if [ $? -ne 0 ]; then
  echo "[错误] 无法创建 STOP 文件，采集可能已结束或未启动。"
else
  echo "[OK] 已通知车机收尾，等待 2 秒让报告写完..."
  sleep 2
fi

# 直接调用同目录的取报告脚本
SCRIPT_DIR=$(cd "$(dirname "$0")" && pwd)
if [ -f "$SCRIPT_DIR/Termux一键_取报告.sh" ]; then
  bash "$SCRIPT_DIR/Termux一键_取报告.sh"
else
  echo "[提示] 未找到取报告脚本，请手动执行: bash Termux一键_取报告.sh"
fi
