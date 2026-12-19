#!/data/data/com.termux/files/usr/bin/bash
# ============================================================
# Termux 一键提前结束  v1.1
# 用法: bash Termux一键_提前结束.sh
# ============================================================

set -u

DIR=$(cd "$(dirname "$0")" && pwd)
OUTDIR=/sdcard/decode_mon

ok()   { printf "  \033[32m[OK]\033[0m %s\n" "$*"; }
warn() { printf "  \033[33m[!]\033[0m %s\n" "$*"; }
err()  { printf "  \033[31m[×]\033[0m %s\n" "$*"; }
info() { printf "  \033[2m%s\033[0m\n" "$*"; }

dev_addr() { adb devices 2>/dev/null | awk '/:555[5-7].*device$/{print $1; exit}'; }

if ! command -v adb >/dev/null 2>&1; then
  err "未找到 adb"
  exit 1
fi

ADDR=$(dev_addr)
if [ -z "$ADDR" ]; then
  adb connect 10.40.72.188:5555 >/dev/null 2>&1
  sleep 1
  ADDR=$(dev_addr)
fi
if [ -z "$ADDR" ] && [ -t 0 ] && [ -f "$DIR/局域网扫描连接.sh" ]; then
  warn "未连接车机，开始扫描当前网络..."
  bash "$DIR/局域网扫描连接.sh" || true
  ADDR=$(dev_addr)
fi
if [ -z "$ADDR" ]; then
  err "车机未连接"
  info "也可以运行: bash $DIR/局域网扫描连接.sh"
  exit 1
fi

printf "\n"
printf "  \033[36m═══ 提前结束采集 ═══\033[0m\n"
adb shell "mkdir -p $OUTDIR; touch $OUTDIR/STOP" >/dev/null 2>&1
ok "已通知车机端收尾"

for i in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15; do
  sleep 1
  ST=$(adb shell "cat $OUTDIR/state.txt 2>/dev/null" 2>/dev/null | tr -d '\r')
  if printf '%s' "$ST" | grep -q '^STATUS=FINISHED'; then
    ok "车机端已收尾"
    break
  fi
  [ "$i" -eq 15 ] && warn "等待收尾超时，直接取当前数据"
done

bash "$DIR/Termux一键_取报告.sh"
exit $?
