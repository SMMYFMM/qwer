#!/data/data/com.termux/files/usr/bin/bash
# ============================================================
# Termux 一键取报告  v3.0
#
# v3.0（2026-12-20）：
#   - 先拉取到临时目录，拉取失败不会把旧文件当新数据，也不会误删车机数据。
#   - 先检查 state.txt：采集仍在 RUNNING 时拒绝取报告，不杀进程、不删数据。
#   - 只有 full.log 拉取成功且车机状态为 FINISHED 时才清理车机数据。
#   - 清理旧 卡顿现场/ 与旧报告，避免上一轮残留。
#   - 时间切片支持跨午夜/跨月。
#
# v2.2（2026-12-19）：
#   - 未连接时自动调用「局域网扫描连接.sh」
#   - 结果保存到脚本所在目录/解码监控结果；不可写时回退 $HOME 并提示
#
# 用法: bash Termux一键_取报告.sh
# ============================================================

set -u

DIR=$(cd "$(dirname "$0")" && pwd)
OUTDIR=/sdcard/decode_mon
REMOTE=/data/local/tmp/decode_monitor.sh
LOCAL="$DIR/解码监控结果"
RAW="$LOCAL/原始日志"
LOGF="$RAW/full.log"
MARKERS="$LOCAL/markers.txt"

ok()   { printf "  \033[32m[OK]\033[0m %s\n" "$*"; }
warn() { printf "  \033[33m[!]\033[0m %s\n" "$*"; }
err()  { printf "  \033[31m[×]\033[0m %s\n" "$*"; }
info() { printf "  \033[2m%s\033[0m\n" "$*"; }

dev_addr() { adb devices 2>/dev/null | awk '/:555[5-7].*device$/{print $1; exit}'; }

printf "\n"
printf "  \033[36m═══ 取报告 ═══\033[0m\n"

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
  err "车机未连接，无法取报告"
  info "如果数据还在车机，先连上再重试；本脚本不会删除车机数据"
  info "也可以运行: bash $DIR/局域网扫描连接.sh"
  exit 1
fi
ok "已连接: $ADDR"

if ! mkdir -p "$RAW" 2>/dev/null; then
  warn "脚本目录不可写: $LOCAL"
  LOCAL="$HOME/解码监控结果"
  RAW="$LOCAL/原始日志"
  LOGF="$RAW/full.log"
  MARKERS="$LOCAL/markers.txt"
  mkdir -p "$RAW" 2>/dev/null || { err "无法创建结果目录: $RAW"; exit 1; }
  info "已改用: $LOCAL"
fi

TMPPULL="$LOCAL/.pull_tmp.$$"
rm -rf "$TMPPULL" 2>/dev/null
mkdir -p "$TMPPULL" 2>/dev/null || { err "无法创建临时目录: $TMPPULL"; exit 1; }
trap 'rm -rf "$TMPPULL" 2>/dev/null' EXIT

pull_optional() {
  local name="$1"
  if adb pull "$OUTDIR/$name" "$TMPPULL/$name" >/dev/null 2>&1 && [ -s "$TMPPULL/$name" ]; then
    return 0
  fi
  rm -f "$TMPPULL/$name" 2>/dev/null
  return 1
}

# ---------- 先看状态，避免把正在运行的采集杀掉 ----------
STATUS=""
PID=""
if pull_optional state.txt; then
  STATUS=$(sed -n 's/^STATUS=//p' "$TMPPULL/state.txt" 2>/dev/null | tr -d '\r' | head -1)
  PID=$(sed -n 's/^PID=//p' "$TMPPULL/state.txt" 2>/dev/null | tr -d '\r' | head -1)
fi
if [ "$STATUS" = "RUNNING" ]; then
  ALIVE=0
  case "$PID" in
    ''|*[!0-9]*) ;;
    *) adb shell "kill -0 $PID" >/dev/null 2>&1 && ALIVE=1 || true ;;
  esac
  if [ "$ALIVE" -eq 0 ]; then
    HB=$(adb shell "cat $OUTDIR/heartbeat 2>/dev/null" 2>/dev/null | tr -d '\r')
    NOWC=$(adb shell "date +%s" 2>/dev/null | tr -d '\r')
    case "$HB:$NOWC" in
      *[!0-9:]*|:*|*:) : ;;
      *)
        AGE=$((NOWC - HB))
        [ "$AGE" -ge 0 ] && [ "$AGE" -le 60 ] && ALIVE=1
        ;;
    esac
  fi
  if [ "$ALIVE" -eq 1 ]; then
    err "车机端采集仍在运行（STATUS=RUNNING，PID=${PID:-?}）"
    info "为避免杀掉采集，本次未取报告、未删除车机数据"
    info "请先用菜单 5「提前结束并取报告」，等收尾完成后再取"
    exit 1
  fi
  warn "状态为 RUNNING 但进程已不在，按异常收尾处理（不会自动清理车机）"
  STATUS="STALE"
fi

# ---------- 拉取 full.log（必需） ----------
if ! adb pull "$OUTDIR/full.log" "$TMPPULL/full.log" >/dev/null 2>&1 || [ ! -s "$TMPPULL/full.log" ]; then
  err "没有拉到 full.log，车机上可能没有数据或拉取失败"
  info "未清理车机数据；检查: adb shell ls -l $OUTDIR"
  exit 1
fi
ok "full.log 已拉取到临时目录"

# 其余文件可选，缺哪个就当作本轮没有，不沿用旧文件
pull_optional 报告.txt      >/dev/null 2>&1 || true
pull_optional 事件现场.txt  >/dev/null 2>&1 || true
pull_optional timeseries.csv >/dev/null 2>&1 || true
pull_optional markers.txt   >/dev/null 2>&1 || true

# ---------- 用临时目录整体替换本地结果 ----------
rm -f "$LOGF" "$LOCAL/报告.txt" "$LOCAL/事件现场.txt" "$LOCAL/timeseries.csv" "$LOCAL/state.txt" "$MARKERS" 2>/dev/null
rm -rf "$LOCAL/卡顿现场" 2>/dev/null
mv -f "$TMPPULL/full.log" "$LOGF" 2>/dev/null || { err "写入 full.log 失败"; exit 1; }
for f in 报告.txt 事件现场.txt timeseries.csv state.txt markers.txt; do
  [ -s "$TMPPULL/$f" ] && mv -f "$TMPPULL/$f" "$LOCAL/$f" 2>/dev/null
done
rm -rf "$TMPPULL" 2>/dev/null
trap - EXIT

LOG_LINES=$(wc -l < "$LOGF" 2>/dev/null)
LOG_SIZE=$(stat -c %s "$LOGF" 2>/dev/null)
ok "full.log: ${LOG_LINES} 行 / $(awk -v b="${LOG_SIZE:-0}" 'BEGIN{printf "%.1f MB", b/1048576}')"

# ---------- 报告 ----------
if [ -s "$LOCAL/报告.txt" ]; then
  echo ""
  echo "════════════ 车机端报告 ════════════"
  cat "$LOCAL/报告.txt"
  echo "════════════════════════════════════"
else
  warn "没有 报告.txt（可能采集未正常收尾），用 full.log 做本地分析"
  echo ""
  echo "════════════ 本地分析（基于 full.log）════════════"
  T_HARD=$(grep -ciE 'wait ve interrupt timeout|wait ve time out|time out to wait decoder|decoder timeOut|mem sync idle bit too long|resetDecoder|VeReset|VideoEngineReset|deinterlace process failed|no free buffer|H264HoldFrameBuffer|drop the stream|B frame is delayed|need find the I frame' "$LOGF" 2>/dev/null)
  T_BS=$(grep -c 'first slice of the frame is not 0' "$LOGF" 2>/dev/null)
  T_CE=$(grep -cE ' E cedarc ' "$LOGF" 2>/dev/null)
  T_HW=$(grep -cE 'HWComposer|SurfaceFlinger' "$LOGF" 2>/dev/null)
  T_AU=$(grep -cE 'AudioTrack|APM_AudioPolicyManager' "$LOGF" 2>/dev/null)
  T_EV=$(grep -cE 'EvsSampleDriver|EvsManager' "$LOGF" 2>/dev/null)
  T_EC=$(grep -cE ' ECSDK| net.easyconn' "$LOGF" 2>/dev/null)
  T_CAR=$(grep -cE ' UCar_| WifiDisplaySink:| SocketChannelReadTask:' "$LOGF" 2>/dev/null)
  echo "解不过来硬错误 : ${T_HARD:-0} 次"
  echo "帧头缺失       : ${T_BS:-0} 次 ← 花屏直接证据"
  echo "cedarc E级     : ${T_CE:-0} 次（兜底）"
  echo "显示合成相关   : ${T_HW:-0} 行"
  echo "音频相关       : ${T_AU:-0} 行"
  echo "360/EVS 相关   : ${T_EV:-0} 行"
  echo "亿连相关       : ${T_EC:-0} 行"
  echo "CarLink相关    : ${T_CAR:-0} 行"
  echo "════════════════════════════════════"
fi

# ---------- CPU（timeseries 第 9 列） ----------
if [ -s "$LOCAL/timeseries.csv" ]; then
  CPU_STAT=$(awk -F, 'NR>1 && $9!="NA" && $9!="" {if(min==""||$9+0<min)min=$9+0; if(max==""||$9+0>max)max=$9+0; n++} END{if(n>0) printf "解码进程CPU: %.1f%% ~ %.1f%%（%d 个采样点）", min, max, n; else print "解码进程CPU: 无有效采样"}' "$LOCAL/timeseries.csv" 2>/dev/null)
  echo ""
  echo "  $CPU_STAT"
  TS_LAST=$(awk -F, 'NR>1 {e=$1} END{print e+0}' "$LOCAL/timeseries.csv" 2>/dev/null)
  [ -n "$TS_LAST" ] && echo "  曲线最后采样点: 第 ${TS_LAST} 秒"
fi

# ---------- 打点切片 ----------
slice_markers() {
  [ -s "$MARKERS" ] || return 0
  [ -s "$LOGF" ] || return 0

  local MDIR="$LOCAL/卡顿现场"
  mkdir -p "$MDIR"
  : > "$MDIR/摘要.txt"

  echo ""
  echo "════════════ 卡顿打点现场 ════════════"
  echo "打点记录:"
  sed 's/^/  /' "$MARKERS"

  local N=0
  while IFS= read -r M; do
    [ -z "$M" ] && continue
    case "$M" in
      [0-9][0-9]-[0-9][0-9]\ [0-9][0-9]:[0-9][0-9]:[0-9][0-9]*) ;;
      *) warn "忽略格式不对的打点: $M"; continue ;;
    esac
    N=$((N + 1))
    local SAFE OUT
    SAFE=$(printf '%s' "$M" | tr ' ' '_' | tr -d ':')
    OUT="$MDIR/打点${N}_${SAFE}.log"

    awk -v c="$M" -v pre=15 -v post=15 '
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

    local LINES HARD BS CE HW AU EV EC
    LINES=$(wc -l < "$OUT" 2>/dev/null); [ -z "$LINES" ] && LINES=0
    HARD=$(grep -ciE 'wait ve interrupt timeout|wait ve time out|time out to wait decoder|decoder timeOut|mem sync idle bit too long|resetDecoder|VeReset|VideoEngineReset|deinterlace process failed|no free buffer|H264HoldFrameBuffer|drop the stream|B frame is delayed|need find the I frame' "$OUT" 2>/dev/null)
    BS=$(grep -c 'first slice of the frame is not 0' "$OUT" 2>/dev/null)
    CE=$(grep -cE ' E cedarc ' "$OUT" 2>/dev/null)
    HW=$(grep -cE 'HWComposer|SurfaceFlinger' "$OUT" 2>/dev/null)
    AU=$(grep -cE 'AudioTrack|APM_AudioPolicyManager' "$OUT" 2>/dev/null)
    EV=$(grep -cE 'EvsSampleDriver|EvsManager' "$OUT" 2>/dev/null)
    EC=$(grep -cE ' ECSDK| net.easyconn' "$OUT" 2>/dev/null)
    CAR=$(grep -cE ' UCar_| WifiDisplaySink:| SocketChannelReadTask:' "$OUT" 2>/dev/null)

    {
      echo ""
      echo "打点 ${N}: ${M}  (前后 15 秒，共 ${LINES} 行)"
      echo "  解不过来硬错误: ${HARD:-0}"
      echo "  帧头缺失      : ${BS:-0}  ← 花屏直接证据"
      echo "  cedarc E级    : ${CE:-0}"
      echo "  显示合成相关  : ${HW:-0}"
      echo "  音频相关      : ${AU:-0}"
      echo "  360/EVS 相关  : ${EV:-0}"
      echo "  亿连相关      : ${EC:-0}"
      echo "  CarLink相关   : ${CAR:-0}"
      echo "  切片文件      : 卡顿现场/$(basename "$OUT")"
    } | tee -a "$MDIR/摘要.txt"
  done < "$MARKERS"

  if [ "$N" -eq 0 ]; then
    warn "markers.txt 里没有有效打点"
  else
    echo ""
    echo "切片已保存: $MDIR/"
    echo "摘要文件  : $MDIR/摘要.txt"
  fi
  echo "════════════════════════════════════"
}

slice_markers

# ---------- 清理车机：只在确认 FINISHED 后执行 ----------
if [ "$STATUS" = "FINISHED" ]; then
  adb shell "rm -rf $OUTDIR; rm -f $REMOTE" >/dev/null 2>&1
  ok "车机端数据已清理（本轮已 FINISHED）"
else
  warn "车机状态为 ${STATUS:-未知}，未自动清理车机数据（避免误删）"
  info "确认不再需要后可手动清理: adb shell rm -rf $OUTDIR"
fi

printf "\n"
ok "报告已保存: $LOCAL/"
info "原始日志: $RAW/full.log"
exit 0
