#!/data/data/com.termux/files/usr/bin/bash
# ============================================================
# Termux 一键取报告  v2.2
#
# v2.2（2026-12-19）：
#   - 未连接时自动调用「局域网扫描连接.sh」
#   - 结果保存到脚本所在目录/解码监控结果；不可写时回退 $HOME 并提示
#
# v2.1（2026-12-18）：
#   - 拉取 markers.txt，并按每个打点时间前后 15 秒切出日志
#     （解码监控结果/卡顿现场/），统计关键事件，直接对照卡顿现场。
#   - timeseries 去掉 NOFULL 列，CPU 改为第 9 列。
#   - 报告与本地分析去掉「取不到完整帧」（D 级空转日志，不是丢帧）。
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
if [ -z "$ADDR" ]; then
  warn "未发现已连接设备，尝试 10.40.72.188:5555 ..."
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
  err "车机未连接，无法取报告"
  info "如果数据还在车机，先连上再重试；本脚本不会删除车机数据（除非拉取成功）"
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

# ---------- 拉取文件 ----------
adb pull "$OUTDIR/报告.txt"      "$LOCAL/" >/dev/null 2>&1
adb pull "$OUTDIR/事件现场.txt"  "$LOCAL/" >/dev/null 2>&1
adb pull "$OUTDIR/timeseries.csv" "$LOCAL/" >/dev/null 2>&1
adb pull "$OUTDIR/state.txt"     "$LOCAL/" >/dev/null 2>&1
adb pull "$OUTDIR/markers.txt"   "$LOCAL/" >/dev/null 2>&1
adb pull "$OUTDIR/full.log"      "$RAW/"   >/dev/null 2>&1

if [ ! -s "$LOGF" ]; then
  err "没有拉到 full.log，车机上可能没有数据"
  info "检查: adb shell ls -l $OUTDIR"
  exit 1
fi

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
  echo "解不过来硬错误 : ${T_HARD:-0} 次"
  echo "帧头缺失       : ${T_BS:-0} 次 ← 花屏直接证据"
  echo "cedarc E级     : ${T_CE:-0} 次（兜底）"
  echo "显示合成相关   : ${T_HW:-0} 行"
  echo "音频相关       : ${T_AU:-0} 行"
  echo "360/EVS 相关   : ${T_EV:-0} 行"
  echo "亿连相关       : ${T_EC:-0} 行"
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
      function tosec(ts,  a, b, hms) {
        split(ts, a, " "); split(a[1], b, "-"); split(a[2], hms, ":");
        return b[2]*86400 + hms[1]*3600 + hms[2]*60 + hms[3];
      }
      BEGIN { base=tosec(c); lo=base-pre; hi=base+post }
      $1 ~ /^[0-9][0-9]-[0-9][0-9]$/ && $2 ~ /^[0-9][0-9]:[0-9][0-9]:[0-9][0-9]/ {
        t=tosec($1 " " $2);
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

# ---------- 清理车机 ----------
adb shell "pkill -f '[d]ecode_monitor.sh' 2>/dev/null; rm -rf $OUTDIR; rm -f $REMOTE" >/dev/null 2>&1

printf "\n"
ok "报告已保存: $LOCAL/"
info "原始日志: $RAW/full.log"
exit 0
