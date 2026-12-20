#!/data/data/com.termux/files/usr/bin/bash
# ============================================================
# Termux 一键启动车机解码监控  v2.2
#
# v2.2（2026-12-19）：
#   - 未连接时自动调用「局域网扫描连接.sh」扫描当前网络并提示连接
#
# v2.1（2026-12-18）：
#   - 第 3 个参数可指定 cedarc 日志级别（默认 W；W 已包含 first slice E 级）
#   - 启动后提示用菜单 8 打点
#   - 车机端日志改为按 tag 过滤，长时间跑体积可控
#
# 用法:
#   bash Termux一键_启动监控.sh [分钟] [采样间隔秒] [cedarc级别]
#   例: bash Termux一键_启动监控.sh 30 5 W
# ============================================================

set -u

DIR=$(cd "$(dirname "$0")" && pwd)
OUTDIR=/sdcard/decode_mon
REMOTE=/data/local/tmp/decode_monitor.sh

MIN=${1:-15}
INTERVAL=${2:-5}
PRIO=${3:-W}

case "$MIN" in ''|*[!0-9]*) MIN=15 ;; esac
case "$INTERVAL" in ''|*[!0-9]*) INTERVAL=5 ;; esac
[ "$INTERVAL" -lt 1 ] && INTERVAL=5
case "$PRIO" in V|D|I|W|E|F) ;; *) PRIO=W ;; esac

SEC=$((MIN * 60))

ok()   { printf "  \033[32m[OK]\033[0m %s\n" "$*"; }
warn() { printf "  \033[33m[!]\033[0m %s\n" "$*"; }
err()  { printf "  \033[31m[×]\033[0m %s\n" "$*"; }
info() { printf "  \033[2m%s\033[0m\n" "$*"; }

printf "\n"
printf "  \033[36m═══ 启动车机解码监控 · %s 分钟 · 间隔 %ss · cedarc=%s ═══\033[0m\n" "$MIN" "$INTERVAL" "$PRIO"

# 1. adb
if ! command -v adb >/dev/null 2>&1; then
  err "未找到 adb，请先 pkg install android-tools"
  exit 1
fi

dev_addr() { adb devices 2>/dev/null | awk '/:555[5-7].*device$/{print $1; exit}'; }
ADDR=$(dev_addr)
if [ -z "$ADDR" ]; then
  if [ -t 0 ] && [ -f "$DIR/局域网扫描连接.sh" ]; then
    warn "未连接车机，开始扫描当前网络..."
    bash "$DIR/局域网扫描连接.sh" || true
    ADDR=$(dev_addr)
  fi
fi
if [ -z "$ADDR" ]; then
  err "没有连接到车机。先执行: adb connect 车机IP:5555"
  info "确认手机和车机在同一网络、车机已开无线调试并授权"
  info "也可以运行: bash $DIR/局域网扫描连接.sh"
  exit 1
fi
ok "已连接: $ADDR"

# 2. root（userdebug 才可；失败则继续用当前身份）
UID_NOW=$(adb shell id -u 2>/dev/null | tr -d '\r')
if [ "$UID_NOW" != "0" ]; then
  info "尝试 adb root ..."
  adb root >/dev/null 2>&1
  sleep 2
  for i in 1 2 3 4 5 6 7 8 9 10; do
    A2=$(dev_addr)
    [ -z "$A2" ] && { adb connect "$ADDR" >/dev/null 2>&1; sleep 1; }
    UID_NOW=$(adb shell id -u 2>/dev/null | tr -d '\r')
    [ "$UID_NOW" = "0" ] && break
    sleep 1
  done
fi
if [ "$UID_NOW" = "0" ]; then
  ok "权限: root"
else
  warn "当前不是 root（id -u=${UID_NOW:-未知}），继续尝试启动"
fi

# 3. SELinux permissive（日志/pid 读取更稳；失败不阻塞）
adb shell "setenforce 0" >/dev/null 2>&1
info "SELinux: $(adb shell getenforce 2>/dev/null | tr -d '\r')"

# 3.5 检查车机上是否已有监控/旧数据，避免误删正在采集的数据
OLD_ST=$(adb shell "cat $OUTDIR/state.txt 2>/dev/null" 2>/dev/null | tr -d '\r')
OLD_STATUS=$(printf '%s\n' "$OLD_ST" | sed -n 's/^STATUS=//p' | head -1)
OLD_PID=$(printf '%s\n' "$OLD_ST" | sed -n 's/^PID=//p' | head -1)
if [ "$OLD_STATUS" = "RUNNING" ] && [ -n "$OLD_PID" ]; then
  case "$OLD_PID" in
    *[!0-9]*) OLD_ALIVE=0 ;;
    *) adb shell "kill -0 $OLD_PID" >/dev/null 2>&1 && OLD_ALIVE=1 || OLD_ALIVE=0 ;;
  esac
  # kill -0 可能因权限失败；再看心跳，60 秒内仍新鲜就当作还在运行。
  if [ "$OLD_ALIVE" -eq 0 ]; then
    OLD_HB=$(adb shell "cat $OUTDIR/heartbeat 2>/dev/null" 2>/dev/null | tr -d '\r')
    OLD_NOW=$(adb shell "date +%s" 2>/dev/null | tr -d '\r')
    case "$OLD_HB:$OLD_NOW" in
      *[!0-9:]*|:*|*:) : ;;
      *)
        OLD_AGE=$((OLD_NOW - OLD_HB))
        [ "$OLD_AGE" -ge 0 ] && [ "$OLD_AGE" -le 60 ] && OLD_ALIVE=1
        ;;
    esac
  fi
  if [ "$OLD_ALIVE" -eq 1 ]; then
    err "车机端已有监控在运行（PID $OLD_PID），已取消启动"
    info "请先结束采集或取报告，再启动新一轮"
    exit 1
  fi
fi
if [ -n "$OLD_ST" ]; then
  warn "车机端已有上一轮数据（状态: ${OLD_STATUS:-未知}）"
  info "继续启动会清空车机上的旧数据；如果还没取报告，请先退出并运行菜单 4"
  if [ -t 0 ]; then
    printf "  确认覆盖并继续？[y/N]: "
    read -r ANS || ANS="N"
    case "$ANS" in
      y|Y|yes|YES) ;;
      *) info "已取消"; exit 1 ;;
    esac
  elif [ "${FORCE:-0}" != "1" ]; then
    err "非交互模式下检测到旧数据，已取消（确认覆盖可设 FORCE=1）"
    exit 1
  fi
fi

# 4. 推送脚本
if [ ! -f "$DIR/车机端_长时间监控.sh" ]; then
  err "缺少车机端脚本: $DIR/车机端_长时间监控.sh"
  exit 1
fi
adb push "$DIR/车机端_长时间监控.sh" "$REMOTE" >/dev/null 2>&1 || {
  err "推送脚本失败"
  exit 1
}
adb shell "chmod 755 $REMOTE" >/dev/null 2>&1
ok "车机端脚本已推送"

# 5. 清理旧数据并启动
adb shell "rm -rf $OUTDIR; mkdir -p $OUTDIR" >/dev/null 2>&1
adb shell "setsid sh $REMOTE $SEC $OUTDIR $INTERVAL $PRIO >/dev/null 2>&1 &" >/dev/null 2>&1

# 6. 等状态文件出现
STARTED=0
for i in 1 2 3 4 5 6 7 8 9 10; do
  sleep 1
  ST=$(adb shell "cat $OUTDIR/state.txt 2>/dev/null" 2>/dev/null | tr -d '\r')
  if printf '%s' "$ST" | grep -q '^STATUS='; then
    STARTED=1
    break
  fi
done

if [ "$STARTED" -eq 1 ]; then
  PID=$(printf '%s\n' "$ST" | sed -n 's/^PID=//p' | head -1)
  ok "采集已启动（PID ${PID:-?}），输出目录 $OUTDIR"
  info "卡顿/花屏时，在另一个 Termux 窗口执行:"
  info "  bash \"$DIR/车机解码_主菜单.sh\" 8"
  info "随时查看状态: bash \"$DIR/车机解码_主菜单.sh\" 3"
  info "结束后取报告: bash \"$DIR/车机解码_主菜单.sh\" 4"
  exit 0
fi

err "启动失败：10 秒内没有看到 state.txt"
info "诊断信息："
adb shell "ps -A 2>/dev/null | grep decode_monitor" 2>/dev/null | tr -d '\r'
adb shell "ls -l $OUTDIR 2>/dev/null" 2>/dev/null | tr -d '\r'
adb shell "logcat -d -t 30 2>/dev/null | grep -iE 'decode_monitor|sdcard|Permission' " 2>/dev/null | tr -d '\r'
info "可手动试: adb shell \"sh $REMOTE 60 $OUTDIR 5 W\""
exit 1
