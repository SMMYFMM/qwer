#!/data/data/com.termux/files/usr/bin/bash
# ============================================================
# Termux 全量日志抓取  v1.2
#
# 原始日志直接落到手机，不占车机存储；适合短时间复现问题。
# 运行中按【回车】打点（记录车机时间），按 q 结束。
#
# v1.2（2026-12-19）：
#   - 未连接时自动调用「局域网扫描连接.sh」；结果目录不可写时回退 $HOME
#
# v1.1（2026-12-18）：
#   - 修正解码库 E 级统计（threadtime 格式是 " E cedarc "，不是 "E/cedarc"）
#   - 打点使用车机时间（adb shell date），避免手机/车机时钟不一致
#   - "空转轮询" 明确标注为 D 级调试日志，不是丢帧
#
# 用法: bash Termux全量日志抓取.sh [分钟，0=手动结束]
# ============================================================

set -u

DIR=$(cd "$(dirname "$0")" && pwd)
LOCAL="$DIR/解码监控结果"
RAW="$LOCAL/原始日志"
NO_ROOT=${NO_ROOT:-0}

MIN=${1:-0}
case "$MIN" in ''|*[!0-9]*) MIN=0 ;; esac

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

if [ "$NO_ROOT" != "1" ]; then
  UID_NOW=$(adb shell id -u 2>/dev/null | tr -d '\r')
  if [ "$UID_NOW" != "0" ]; then
    info "尝试 adb root ..."
    adb root >/dev/null 2>&1
    sleep 2
    for i in 1 2 3 4 5; do
      A2=$(dev_addr)
      [ -z "$A2" ] && { adb connect "$ADDR" >/dev/null 2>&1; sleep 1; }
      UID_NOW=$(adb shell id -u 2>/dev/null | tr -d '\r')
      [ "$UID_NOW" = "0" ] && break
      sleep 1
    done
  fi
  adb shell "setenforce 0" >/dev/null 2>&1
fi

if ! mkdir -p "$RAW" 2>/dev/null; then
  warn "脚本目录不可写: $LOCAL"
  LOCAL="$HOME/解码监控结果"
  RAW="$LOCAL/原始日志"
  mkdir -p "$RAW" 2>/dev/null || { err "无法创建结果目录: $RAW"; exit 1; }
  info "已改用: $LOCAL"
fi
STAMP=$(date +%Y%m%d_%H%M%S)
LOGF="$RAW/全量日志_${STAMP}.log"
MARKERS="$RAW/全量打点_${STAMP}.txt"
: > "$LOGF"
: > "$MARKERS"

printf "\n"
printf "  \033[36m═══ 全量日志抓取 ═══\033[0m\n"
info "保存到: $LOGF"
info "按【回车】打点，按 q 结束；${MIN} 分钟后自动结束"
printf "\n"

# 车机时间起点，确保从"此刻"开始抓
TIM=$(adb shell "date '+%m-%d %H:%M:%S.000'" 2>/dev/null | tr -d '\r')
case "$TIM" in
  [0-9][0-9]-[0-9][0-9]\ [0-9][0-9]:[0-9][0-9]:[0-9][0-9]*) ;;
  *) TIM="";;
esac

if [ -n "$TIM" ]; then
  adb shell "logcat -v threadtime -b all -T '$TIM'" > "$LOGF" 2>/dev/null &
else
  adb shell "logcat -v threadtime -b all" > "$LOGF" 2>/dev/null &
fi
LOGPID=$!

START=$(date +%s)
[ "$MIN" -gt 0 ] && END=$((START + MIN * 60)) || END=0

MARK_N=0
while :; do
  NOW=$(date +%s)
  if [ "$END" -gt 0 ] && [ "$NOW" -ge "$END" ]; then
    break
  fi
  if ! kill -0 "$LOGPID" 2>/dev/null; then
    warn "adb logcat 已退出（连接断开？）"
    break
  fi

  CH=""
  if read -r -t 2 CH; then
    case "$CH" in
      q|Q) break ;;
      *)
        CT=$(adb shell "date '+%m-%d %H:%M:%S'" 2>/dev/null | tr -d '\r')
        case "$CT" in
          [0-9][0-9]-[0-9][0-9]\ [0-9][0-9]:[0-9][0-9]:[0-9][0-9]) ;;
          *) CT=$(date '+%m-%d %H:%M:%S') ;;
        esac
        echo "$CT" >> "$MARKERS"
        MARK_N=$((MARK_N + 1))
        printf "\r  \033[33m[打点 %d]\033[0m %s\n" "$MARK_N" "$CT"
        ;;
    esac
  else
    RC=$?
    # read 超时返回 >128；EOF/错误返回 1..128，直接结束
    if [ "$RC" -le 128 ] && [ "$RC" -ne 0 ]; then
      break
    fi
  fi
done

kill "$LOGPID" 2>/dev/null
wait "$LOGPID" 2>/dev/null
sleep 1

LINES=$(wc -l < "$LOGF" 2>/dev/null)
SIZE=$(stat -c %s "$LOGF" 2>/dev/null)
HARD=$(grep -ciE 'wait ve interrupt timeout|wait ve time out|time out to wait decoder|decoder timeOut|mem sync idle bit too long|resetDecoder|VeReset|VideoEngineReset|deinterlace process failed|no free buffer|H264HoldFrameBuffer|drop the stream|B frame is delayed|need find the I frame' "$LOGF" 2>/dev/null)
BS=$(grep -c 'first slice of the frame is not 0' "$LOGF" 2>/dev/null)
T_ERR=$(grep -cE ' E cedarc ' "$LOGF" 2>/dev/null)
T_NOFULL=$(grep -c 'have no fullFrame' "$LOGF" 2>/dev/null)
T_HW=$(grep -cE 'HWComposer|SurfaceFlinger' "$LOGF" 2>/dev/null)
T_EV=$(grep -cE 'EvsSampleDriver|EvsManager|EvsApp' "$LOGF" 2>/dev/null)

printf "\n"
printf "  \033[36m═══ 抓取完成 ═══\033[0m\n"
echo "  日志行数      : ${LINES:-0}"
echo "  日志大小      : $(awk -v b="${SIZE:-0}" 'BEGIN{printf "%.1f MB", b/1048576}')"
echo "  解不过来硬错误: ${HARD:-0}"
echo "  帧头缺失      : ${BS:-0}  ← 花屏直接证据"
echo "  解码库E级日志 : ${T_ERR:-0}"
echo "  空转轮询(D级) : ${T_NOFULL:-0}  ← 调试日志，不是丢帧"
echo "  显示合成相关  : ${T_HW:-0}"
echo "  360/EVS 相关  : ${T_EV:-0}"
echo "  打点数        : ${MARK_N}"

# 有打点则切前后 30s / 10s
if [ "$MARK_N" -gt 0 ] && [ -s "$MARKERS" ]; then
  MDIR="$RAW/全量打点切片_${STAMP}"
  mkdir -p "$MDIR"
  : > "$MDIR/摘要.txt"
  N=0
  while IFS= read -r M; do
    [ -z "$M" ] && continue
    N=$((N + 1))
    SAFE=$(printf '%s' "$M" | tr ' ' '_' | tr -d ':')
    OUT="$MDIR/打点${N}_${SAFE}.log"
    awk -v c="$M" -v pre=30 -v post=10 '
      function doy(m,d,  i,md) {
        split("0 31 59 90 120 151 181 212 243 273 304 334", md, " ");
        return md[m+0] + d;
      }
      function tosec(ts,  a,b,hms) {
        split(ts, a, " "); split(a[1], b, "-"); split(a[2], hms, ":");
        return doy(b[1], b[2])*86400 + hms[1]*3600 + hms[2]*60 + hms[3];
      }
      BEGIN { base=tosec(c); lo=base-pre; hi=base+post }
      $1 ~ /^[0-9][0-9]-[0-9][0-9]$/ && $2 ~ /^[0-9][0-9]:[0-9][0-9]:[0-9][0-9]/ {
        t=tosec($1 " " $2);
        d=t-base;
        if (d < -15768000) t+=31536000;
        if (d >  15768000) t-=31536000;
        if (t>=lo && t<=hi) print;
      }' "$LOGF" > "$OUT" 2>/dev/null
    L=$(wc -l < "$OUT" 2>/dev/null)
    {
      echo "打点 ${N}: ${M}  切片 ${L:-0} 行 -> $(basename "$OUT")"
    } | tee -a "$MDIR/摘要.txt"
  done < "$MARKERS"
  echo "  打点切片      : $MDIR/"
fi

printf "\n"
ok "完成"
exit 0
