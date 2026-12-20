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
ST0=$(adb shell "cat $OUTDIR/state.txt 2>/dev/null" 2>/dev/null | tr -d '\r')
STATUS0=$(printf '%s\n' "$ST0" | sed -n 's/^STATUS=//p' | head -1)
if [ "$STATUS0" = "FINISHED" ]; then
  ok "车机端已经收尾"
  bash "$DIR/Termux一键_取报告.sh"
  exit $?
fi
if [ "$STATUS0" != "RUNNING" ]; then
  warn "没有检测到运行中的采集（状态: ${STATUS0:-无}）"
  info "如果数据还在车机，可直接用菜单 4 取报告"
  exit 1
fi

PID0=$(printf '%s\n' "$ST0" | sed -n 's/^PID=//p' | head -1)
ALIVE0=0
case "$PID0" in
  ''|*[!0-9]*) ;;
  *) adb shell "kill -0 $PID0" >/dev/null 2>&1 && ALIVE0=1 || true ;;
esac
if [ "$ALIVE0" -eq 0 ]; then
  HB0=$(adb shell "cat $OUTDIR/heartbeat 2>/dev/null" 2>/dev/null | tr -d '\r')
  NOW0=$(adb shell "date +%s" 2>/dev/null | tr -d '\r')
  case "$HB0:$NOW0" in
    *[!0-9:]*|:*|*:) : ;;
    *)
      AGE0=$((NOW0 - HB0))
      [ "$AGE0" -ge 0 ] && [ "$AGE0" -le 60 ] && ALIVE0=1
      ;;
  esac
fi
if [ "$ALIVE0" -eq 0 ]; then
  warn "状态为 RUNNING 但采集进程已不在，按异常收尾取报告（不自动清理车机）"
  bash "$DIR/Termux一键_取报告.sh"
  exit $?
fi

adb shell "mkdir -p $OUTDIR; touch $OUTDIR/STOP" >/dev/null 2>&1
ok "已通知车机端收尾，最多等待 90 秒"

FINISHED=0
i=1
while [ "$i" -le 90 ]; do
  sleep 1
  ST=$(adb shell "cat $OUTDIR/state.txt 2>/dev/null" 2>/dev/null | tr -d '\r')
  if printf '%s' "$ST" | grep -q '^STATUS=FINISHED'; then
    ok "车机端已收尾"
    FINISHED=1
    break
  fi
  i=$((i + 1))
done

if [ "$FINISHED" -ne 1 ]; then
  warn "等待 90 秒仍未 FINISHED（可能正在做现场快照）"
  info "为避免误删，本次未强制取报告；请稍后再用菜单 4"
  exit 1
fi

bash "$DIR/Termux一键_取报告.sh"
exit $?
