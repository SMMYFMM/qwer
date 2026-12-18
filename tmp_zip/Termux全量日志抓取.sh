#!/data/data/com.termux/files/usr/bin/bash
# ============================================================
# Termux 端：全量日志抓取 + 花屏打点 + 自动切片   v1.0
#
# 等价于程序员给的这条命令，但更好用：
#   adb -s <车机序列号> logcat -v threadtime > car.log
#
# 用法:
#   bash Termux全量日志抓取.sh            # 不限时，自己按 q 结束
#   bash Termux全量日志抓取.sh 15         # 最多抓 15 分钟，到点自动停
#   bash Termux全量日志抓取.sh 0 10.40.72.188:5555   # 指定设备地址
#
# 特点:
#   1. 日志落【手机】本地，不占车机存储、不依赖车机进程存活
#   2. 花屏时按一下回车就自动记下【车机时间】，不用你记时间点
#   3. logcat 断了会自动重连重启，无线不稳也不丢档
#   4. 结束后自动按打点切片，生成可直接发给程序员的文件
#   5. 顺便对同一份日志做一次解码错误判定，自己先知道结论
#
# 切片窗口可调（默认 打点前 30 秒 / 后 10 秒）:
#   PRE_SEC=60 POST_SEC=20 bash Termux全量日志抓取.sh 15
# ============================================================

DIR=$(cd "$(dirname "$0")" && pwd)
MIN=${1:-0}
FIX_ADDR=$2
# 切片窗口：往前多截、往后少截。
# 因为"你看到花屏"到"按下回车"有 2~5 秒延迟，
# 真正的花屏时刻在打点之前，所以前窗必须比后窗大。
PRE_SEC=${PRE_SEC:-30}
POST_SEC=${POST_SEC:-10}

STAMP=$(date +%Y%m%d_%H%M%S)
WORK="$DIR/全量日志"
RAW="$WORK/raw_$STAMP.log"
MARK="$WORK/markers_$STAMP.txt"
META="$WORK/meta_$STAMP.txt"
ERRLOG="$WORK/logcat_err.log"

if [ -t 1 ]; then
  C_OK=$'\033[32m'; C_WARN=$'\033[33m'; C_ERR=$'\033[31m'
  C_CYAN=$'\033[36m'; C_DIM=$'\033[2m'; C_RST=$'\033[0m'
else
  C_OK=""; C_WARN=""; C_ERR=""; C_CYAN=""; C_DIM=""; C_RST=""
fi
ok()   { printf "  ${C_OK}[OK]${C_RST} %s\n" "$*"; }
warn() { printf "  ${C_WARN}[!]${C_RST} %s\n" "$*"; }
err()  { printf "  ${C_ERR}[x]${C_RST} %s\n" "$*"; }
info() { printf "  ${C_DIM}%s${C_RST}\n" "$*"; }
hr()   { printf "  ${C_DIM}────────────────────────────────────────${C_RST}\n"; }

mkdir -p "$WORK" || { err "无法创建目录 $WORK"; exit 1; }

# ---------- 连接 ----------
pick_addr() {
  if [ -n "$FIX_ADDR" ]; then ADDR="$FIX_ADDR"; return 0; fi
  ADDR=$(adb devices 2>/dev/null | awk '/:555[5-7].*device$/{print $1; exit}')
  [ -n "$ADDR" ] && return 0
  adb connect 10.40.72.188:5555 >/dev/null 2>&1
  sleep 1
  ADDR=$(adb devices 2>/dev/null | awk '/:555[5-7].*device$/{print $1; exit}')
  [ -n "$ADDR" ]
}

ensure() {
  adb devices 2>/dev/null | grep -q "device$" && return 0
  [ -n "$ADDR" ] && adb connect "$ADDR" >/dev/null 2>&1
  sleep 1
  adb devices 2>/dev/null | grep -q "device$"
}

printf "\n  ${C_CYAN}═══ 全量日志抓取 ═══${C_RST}\n"
command -v adb >/dev/null 2>&1 || { err "未安装 adb"; exit 1; }

if ! pick_addr; then
  err "车机未连接"
  info "先执行: adb connect 车机IP:5555"
  info "或: bash $0 15 车机IP:5555"
  exit 1
fi
ok "已连接: $ADDR"

# ---------- root（为了 -b all 能读全部缓冲区） ----------
SKEW=0
HAVE_ROOT=0
if [ "${NO_ROOT:-0}" = "1" ]; then
  # 与另一个脚本并行时用：对方已 root，自己再 root 会重启 adbd 打断对方日志流
  printf "  跳过 root ${C_DIM}(NO_ROOT=1)${C_RST}\n"
  ensure || { err "车机未连接"; exit 1; }
else
  printf "  尝试获取 root 权限..."
  adb -s "$ADDR" root >/dev/null 2>&1
  sleep 2
  adb connect "$ADDR" >/dev/null 2>&1
  for i in 1 2 3 4 5 6 7 8; do
    adb devices 2>/dev/null | grep -q "device$" && break
    sleep 1
  done
  ensure || { err "root 后连接失败，请手动: adb connect $ADDR"; exit 1; }
fi
IDOUT=$(adb -s "$ADDR" shell id 2>/dev/null | tr -d '\r')
case "$IDOUT" in
  *uid=0*) HAVE_ROOT=1; printf " ${C_OK}已 root${C_RST}\n" ;;
  *)       printf " ${C_WARN}shell 权限，将只抓可读缓冲区${C_RST}\n" ;;
esac

# ---------- 时间校准（关键：日志时间是车机时间） ----------
calib() {
  local d p
  d=$(adb -s "$ADDR" shell date +%s 2>/dev/null | tr -d '\r ')
  p=$(date +%s)
  case "$d" in ''|*[!0-9]*) return 1 ;; esac
  SKEW=$((d - p))
  return 0
}
if calib; then
  ok "时间已校准（车机比手机 $( [ "$SKEW" -ge 0 ] && echo 快 || echo 慢 ) $(( SKEW<0 ? -SKEW : SKEW )) 秒）"
else
  warn "时间校准失败，打点时间可能偏移"
fi

DEV_MODEL=$(adb -s "$ADDR" shell "getprop ro.product.model 2>/dev/null" | tr -d '\r')
DEV_VER=$(adb -s "$ADDR" shell "getprop ro.build.version.release 2>/dev/null" | tr -d '\r')

# ---------- 元信息 ----------
BUFMODE="all"
LOGPID=""
RESTARTS=0
{
  echo "# 全量日志元信息"
  echo "开始时间_手机 = $(date '+%Y-%m-%d %H:%M:%S')"
  echo "设备地址     = $ADDR"
  echo "设备型号     = $DEV_MODEL"
  echo "安卓版本     = $DEV_VER"
  echo "root         = $HAVE_ROOT"
  echo "时钟偏差_秒  = $SKEW  (正=车机比手机快)"

} > "$META"

# ---------- 启动 logcat（带降级与守护） ----------
STOPPING=0

start_logcat() {
  # 注意：不清空文件。重连重启时必须保留已抓到的内容
  adb -s "$ADDR" logcat -v threadtime -b all >> "$RAW" 2>>"$ERRLOG" &
  LOGPID=$!
  sleep 2
  if ! kill -0 "$LOGPID" 2>/dev/null; then
    # -b all 不被支持时退回默认缓冲区
    BUFMODE="default"
    adb -s "$ADDR" logcat -v threadtime >> "$RAW" 2>>"$ERRLOG" &
    LOGPID=$!
    sleep 2
  fi
}

: > "$RAW"
printf "  启动 logcat (%s 缓冲区)..." "-b $BUFMODE"
start_logcat
if kill -0 "$LOGPID" 2>/dev/null; then
  printf " ${C_OK}OK${C_RST}\n"
else
  warn "logcat 首次启动即退出，交由守护自动重试（最多 10 次）"
  info "错误输出: $(tail -3 "$ERRLOG" 2>/dev/null | tr '\n' ' ')"
fi

START_TS=$(date +%s)
if [ "$MIN" -gt 0 ] 2>/dev/null; then
  LIMIT=$((MIN * 60))
else
  LIMIT=0
fi

: > "$MARK"
MN=0

line_count() { [ -f "$RAW" ] && wc -l < "$RAW" 2>/dev/null | tr -d ' ' || echo 0; }

do_mark() {
  MN=$((MN + 1))
  local now devts el
  now=$(date +%s)
  devts=$((now + SKEW))
  el=$((now - START_TS))
  # 车机时间，格式与 logcat 完全一致：MM-DD HH:MM:SS
  local dts
  dts=$(date -d "@$devts" "+%m-%d %H:%M:%S" 2>/dev/null)
  [ -z "$dts" ] && dts=$(date -r "$devts" "+%m-%d %H:%M:%S" 2>/dev/null)
  printf "%s|%s|+%s|%s\n" "$dts" "$(date '+%H:%M:%S')" "$el" "$NOTE" >> "$MARK"
  printf "\n  ${C_OK}[打点 #%d]${C_RST} 车机时间 %s  已运行 %s  %s\n" \
    "$MN" "$dts" "$(printf '%02d:%02d' $((el/60)) $((el%60)))" "$NOTE"
}

# ---------- 主循环 ----------
printf "\n"
hr
printf "  ${C_OK}现在开始投屏。出现花屏时，按一下回车（或输入任意字）打点。${C_RST}\n"
printf "  ${C_DIM}q + 回车 = 结束     c + 回车 = 看当前统计${C_RST}\n"
hr
printf "\n"

LAST_CAL=$START_TS
LAST_PRINT=$START_TS
while :; do
  NOTE=""
  if read -r -t 2 -p "" CH; then
    case "$CH" in
      q|Q) break ;;
      c|C)
        printf "\r  已运行 %s  日志 %s 行  打点 %d 次  重启 %d 次\n" \
          "$(printf '%02d:%02d' $(( ($(date +%s)-START_TS)/60 )) $(( ($(date +%s)-START_TS)%60 )))" \
          "$(line_count)" "$MN" "$RESTARTS"
        continue ;;
      *) NOTE="${CH:-（花屏打点）}"; do_mark; continue ;;
    esac
  else
    # 超时（没输入）：只做守护检查；非交互环境读到 EOF 则退出
    RC=$?
    if [ "$RC" -le 128 ] && [ ! -t 0 ]; then break; fi
  fi

  # 守护 1：logcat 进程活着吗
  if ! kill -0 "$LOGPID" 2>/dev/null; then
    RESTARTS=$((RESTARTS + 1))
    if [ "$RESTARTS" -gt 10 ]; then
      err "logcat 连续 10 次启动失败，已停止。请检查: cat $ERRLOG"
      break
    fi
    printf "\r  ${C_WARN}[!] logcat 断了，正在重连重启（第 %d 次）...${C_RST}\n" "$RESTARTS"
    ensure && start_logcat
    continue
  fi

  # 守护 2：每 30 秒重校时间，防漂移
  NOW=$(date +%s)
  if [ $((NOW - LAST_CAL)) -ge 30 ]; then
    calib >/dev/null 2>&1
    LAST_CAL=$NOW
  fi

  # 到点退出
  if [ "$LIMIT" -gt 0 ] && [ $((NOW - START_TS)) -ge "$LIMIT" ]; then
    break
  fi

  # 每 5 秒刷一行进度
  if [ $((NOW - LAST_PRINT)) -ge 5 ]; then
    LAST_PRINT=$NOW
    EL=$((NOW - START_TS))
    printf "\r  ${C_DIM}已抓 %02d:%02d  日志 %s 行  打点 %d 次${C_RST}   " \
      $((EL/60)) $((EL%60)) "$(line_count)" "$MN"
  fi
done

# ---------- 收尾 ----------
STOPPING=1
printf "\n\n  ${C_DIM}正在停止 logcat...${C_RST}\n"
kill "$LOGPID" 2>/dev/null
sleep 1
kill -9 "$LOGPID" 2>/dev/null
sleep 1

END_TS=$(date +%s)
TOTAL=$((END_TS - START_TS))
LINES=$(line_count)

{
  echo "结束时间_手机 = $(date '+%Y-%m-%d %H:%M:%S')"
  echo "总时长_秒     = $TOTAL"
  echo "日志行数      = $LINES"
  echo "打点次数      = $MN"
  echo "logcat重启    = $RESTARTS"
  echo "缓冲配置      = -b $BUFMODE"
} >> "$META"

printf "\n"
hr
printf "  ${C_OK}抓取结束${C_RST}  总时长 %02d:%02d  日志 %s 行  打点 %d 次  重启 %d 次\n" \
  $((TOTAL/60)) $((TOTAL%60)) "$LINES" "$MN" "$RESTARTS"
hr

if [ "$LINES" -lt 50 ]; then
  warn "日志行数异常少（$LINES 行），可能没抓到。检查 logcat 错误："
  info "cat $ERRLOG"
fi

# ============================================================
# 切片：每个打点取「前 PRE_SEC 秒 ~ 后 POST_SEC 秒」
# ============================================================
slice_all() {
  [ "$MN" -eq 0 ] && { warn "没有打点，不生成切片（可看全量文件）"; return 0; }
  local n=0
  while IFS='|' read -r CTS PTS EL NOTE; do
    n=$((n + 1))
    [ -z "$CTS" ] && continue
    local out="$WORK/给程序员_切片${n}_$(echo "$CTS" | tr ' ' '_' | tr -d ':').log"
    awk -v c="$CTS" -v pre="$PRE_SEC" -v post="$POST_SEC" '
      function tosec(ts,  a,b,hms,s) {
        split(ts, a, " ")
        split(a[1], b, "-")
        split(a[2], hms, ":")
        s = b[2]*86400 + hms[1]*3600 + hms[2]*60 + hms[3]
        return s
      }
      BEGIN { base = tosec(c); lo = base - pre; hi = base + post }
      $1 ~ /^[0-9][0-9]-[0-9][0-9]$/ && $2 ~ /^[0-9][0-9]:[0-9][0-9]:[0-9][0-9]/ {
        t = tosec($1 " " $2)
        if (t >= lo && t <= hi) print
      }
    ' "$RAW" > "$out" 2>/dev/null
    local got
    got=$( [ -f "$out" ] && wc -l < "$out" | tr -d ' ' || echo 0 )
    printf "  ${C_OK}[切片 %d]${C_RST} %s  前%s后%s秒  %s 行  %s\n" \
      "$n" "$CTS" "$PRE_SEC" "$POST_SEC" "$got" "$(basename "$out")"
  done < "$MARK"
}

if [ "$MN" -gt 0 ]; then
  printf "\n  ${C_CYAN}按打点切片（每个取前 %s 秒 ~ 后 %s 秒）${C_RST}\n" "$PRE_SEC" "$POST_SEC"
  slice_all
fi

# ============================================================
# 本地判定：同一份日志，自己先出结论
# ============================================================
printf "\n  ${C_CYAN}解码错误判定（同一份日志）${C_RST}\n"

cnt_e() { local v; v=$(grep -aciE "$1" "$RAW" 2>/dev/null); [ -z "$v" ] && v=0; echo "$v"; }
cnt_f() { local v; v=$(grep -acF "$1" "$RAW" 2>/dev/null); [ -z "$v" ] && v=0; echo "$v"; }

T_TIMEOUT=$(cnt_e 'wait ve interrupt timeout|wait ve time out|time out to wait decoder|decoder timeOut|mem sync idle bit too long')
T_RESET=$(cnt_e 'resetDecoder|VeReset|VideoEngineReset|deinterlace process failed')
T_NOBUF=$(cnt_e 'no free buffer|H264HoldFrameBuffer')
T_DROP=$(cnt_e 'drop the stream|B frame is delayed|need find the I frame')
T_NOFULL=$(cnt_f 'have no fullFrame')
T_ERR=$(cnt_e 'E/cedarc|E/libVE|E/libvdecoder|E/libawh264|E/libawh265')
HARD=$((T_TIMEOUT + T_RESET + T_NOBUF + T_DROP))
HAS_DEC=$(cnt_e 'cedarc|libOmxVdec|libvdecoder|libVE|libawh264')

printf "  VPU超时      : %s\n" "$T_TIMEOUT"
printf "  被迫复位     : %s\n" "$T_RESET"
printf "  缓冲耗尽     : %s\n" "$T_NOBUF"
printf "  丢帧/等I帧   : %s\n" "$T_DROP"
printf "  取不到完整帧 : %s （输入侧信号，非解码错误）\n" "$T_NOFULL"
printf "  解码库E级日志: %s\n" "$T_ERR"
printf "  解码器日志行 : %s （0 说明根本没走解码）\n" "$HAS_DEC"
printf "\n"

if [ "$HAS_DEC" -eq 0 ]; then
  printf "  【结论】${C_WARN}没抓到解码器日志${C_RST}\n"
  info "可能原因：这段时间没在投屏 / 抓取时解码未启动 / 日志被限流"
elif [ "$HARD" -eq 0 ]; then
  printf "  【结论】${C_OK}没有出现解不过来的错误${C_RST}\n"
  info "这 %s 分钟内，解码器没有超时/复位/缓冲耗尽/丢帧" "$(printf '%02d:%02d' $((TOTAL/60)) $((TOTAL%60)))"
  info "花屏若仍出现，更可能来自输入数据流（编码端/传输），而非解码算力"
else
  printf "  【结论】${C_ERR}检测到 %s 次解码异常${C_RST}\n" "$HARD"
  info "去看 事件现场 切片，确认是否与花屏时刻重合"
fi

# ============================================================
# 交付摘要
# ============================================================
printf "\n"
hr
printf "  ${C_CYAN}文件位置${C_RST}\n"
printf "  全量原始日志 : %s\n" "$RAW"
printf "  打点记录     : %s\n" "$MARK"
printf "  元信息       : %s\n" "$META"
[ "$MN" -gt 0 ] && printf "  给程序员的切片: %s/给程序员_切片*.log\n" "$WORK"
printf "  文件大小     : %s\n" "$(du -h "$RAW" 2>/dev/null | awk '{print $1}')"
hr

printf "\n  ${C_DIM}发给程序员时，只需给「给程序员_切片*.log」+「markers 打点记录」${C_RST}\n"
printf "  ${C_DIM}切片里就是花屏那几秒的原始日志，比几百 MB 全量文件好用${C_RST}\n\n"
