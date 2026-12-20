#!/data/data/com.termux/files/usr/bin/bash
# ============================================================
# CarLink / 互联日志诊断脚本  v1.0
#
# 用法（Termux）：
#   bash CarLink日志诊断.sh
#
# 作用：
#   自动找当前 CarLink(com.wt.phonelink) 的 PID，
#   抓取它的最近日志、用到的 tag、eryalinkcore 日志，
#   并保存到脚本目录下的 CarLink诊断结果_时间.txt。
#
# 不删除车机文件；只在脚本目录下建一个临时 raw 文件，结束后自动删除。
# ============================================================

set -u

DIR=$(cd "$(dirname "$0")" && pwd)
OUT="$DIR/CarLink诊断结果_$(date +%Y%m%d_%H%M%S).txt"
RAW="$DIR/.carlink_raw.$$"

ok()   { printf "  \033[32m[OK]\033[0m %s\n" "$*"; }
warn() { printf "  \033[33m[!]\033[0m %s\n" "$*"; }
err()  { printf "  \033[31m[×]\033[0m %s\n" "$*"; }
info() { printf "  \033[2m%s\033[0m\n" "$*"; }

if ! command -v adb >/dev/null 2>&1; then
  err "未找到 adb，请先执行: pkg install android-tools"
  exit 1
fi

if ! adb devices 2>/dev/null | grep -q 'device$'; then
  if [ -f "$DIR/局域网扫描连接.sh" ]; then
    warn "车机未连接，先扫描当前网络..."
    bash "$DIR/局域网扫描连接.sh" || true
  fi
fi
if ! adb devices 2>/dev/null | grep -q 'device$'; then
  err "车机仍未连接，无法诊断"
  exit 1
fi

# 所有输出同时显示并写入结果文件
exec > >(tee "$OUT") 2>&1
trap 'rm -f "$RAW" 2>/dev/null' EXIT

printf "\n"
printf "  \033[36m═══ CarLink / 互联日志诊断 ═══\033[0m\n"
printf "  时间: %s\n" "$(date '+%Y-%m-%d %H:%M:%S')"
printf "  结果: %s\n\n" "$OUT"

echo "===== adb devices ====="
adb devices

echo ""
echo "===== 当前前台 Activity ====="
adb shell "dumpsys window windows | grep -E 'mCurrentFocus|mFocusedApp'" 2>/dev/null | tr -d '\r'

echo ""
echo "===== 相关进程 ====="
adb shell "ps -A | grep -E 'com.wt.phonelink|eryalinkcore|net.easyconn|com.baidu.carlifevehicle' | grep -v grep" 2>/dev/null | tr -d '\r'

echo ""
echo "===== CarLink 包信息 ====="
adb shell "dumpsys package com.wt.phonelink | grep -E 'versionName|versionCode|codePath|sourceDir'" 2>/dev/null | tr -d '\r'

# 动态取 PID：每次重启都会变，不依赖 pidof
PIDS=$(adb shell "ps -A | grep 'com.wt.phonelink' | grep -v grep | awk '{print \$2}'" 2>/dev/null | tr -d '\r')
EPID=$(adb shell "ps -A | grep 'eryalinkcore' | grep -v grep | awk '{print \$2}' | head -1" 2>/dev/null | tr -d '\r')

echo ""
echo "CarLink PIDs: ${PIDS:-无}"
echo "eryalinkcore PID: ${EPID:-无}"

if [ -z "$PIDS" ]; then
  warn "没有找到 com.wt.phonelink 进程"
  info "请先打开 CarLink 并连接手机，再重新运行本脚本"
fi

echo ""
echo "===== 拉取 logcat -b all -d 到临时文件 ====="
if ! adb shell "logcat -b all -d" > "$RAW" 2>/dev/null; then
  err "拉取 logcat 失败"
  exit 1
fi
RAW_LINES=$(wc -l < "$RAW" 2>/dev/null | tr -d ' ')
RAW_SIZE=$(stat -c %s "$RAW" 2>/dev/null | tr -d ' ')
ok "原始日志 ${RAW_LINES:-0} 行 / $(awk -v b="${RAW_SIZE:-0}" 'BEGIN{printf "%.1f MB", b/1048576}')"

if [ -n "$PIDS" ]; then
  for p in $PIDS; do
    echo ""
    echo "===== CarLink PID $p 最近 120 行 ====="
    grep " $p " "$RAW" 2>/dev/null | tail -120
  done

  echo ""
  echo "===== CarLink 用到的 tag 统计（前 40）====="
  for p in $PIDS; do
    grep " $p " "$RAW" 2>/dev/null
  done | awk '{print $6}' | sort | uniq -c | sort -nr | head -40
fi

if [ -n "$EPID" ]; then
  echo ""
  echo "===== eryalinkcore PID $EPID 最近 100 行 ====="
  grep " $EPID " "$RAW" 2>/dev/null | tail -100

  echo ""
  echo "===== eryalinkcore 用到的 tag 统计（前 20）====="
  grep " $EPID " "$RAW" 2>/dev/null | awk '{print $6}' | sort | uniq -c | sort -nr | head -20
fi

echo ""
echo "===== 关键词匹配日志（最近 150 行）====="
grep -iE 'carlink|ucar|phonelink|eryalink|easyconn|carlife' "$RAW" 2>/dev/null | tail -150

echo ""
echo "===== 诊断完成 ====="
echo "结果文件: $OUT"
echo "把这个文件发给对方即可。"
