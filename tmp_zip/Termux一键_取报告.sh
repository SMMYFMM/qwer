#!/data/data/com.termux/files/usr/bin/bash
# ============================================================
# Termux 端：取报告  v2.0
#
# 用法: bash Termux一键_取报告.sh
#
# v2 核心改进 —— "永不空手而归"：
#   1. 先拉车机报告（v2 车机端每轮都刷新报告，通常一定有）
#   2. 报告缺失也不怕：把 full.log 拉回来，在手机本地直接分析出结论
#   3. 拉不到日志才报错，并打印车机端完整诊断信息
#   4. 取完自动清理车机残留（本地保留全部结果）
# ============================================================

OUTDIR=/sdcard/decode_mon
# 结果目录必须用绝对路径，跟着脚本走。
# 原来写 "./解码监控结果" 是相对"当前工作目录"的，而 Termux 启动时 cwd 是
# /data/data/com.termux/files/home（app 私有目录，手机文件管理器看不到），
# 于是取回来的报告落在 home 下，主菜单却提示 /sdcard/1/...，两边对不上。
DIR=$(cd "$(dirname "$0")" && pwd)
LOCAL="$DIR/解码监控结果"

echo "===== 拉取车机监控结果 ====="

# ---------- 1. 连接（必要时自动重连） ----------
if ! adb devices | grep -q 'device$'; then
  DEV_ADDR=$(adb devices | grep -E ':5555|:5556|:5557' | awk '{print $1}' | head -1)
  [ -n "$DEV_ADDR" ] && adb connect "$DEV_ADDR" >/dev/null 2>&1
  adb connect 10.40.72.188:5555 >/dev/null 2>&1
  sleep 1
fi
if ! adb devices | grep -q 'device$'; then
  echo "[错误] 车机未连接。请先: adb connect 10.40.72.188:5555"
  exit 1
fi

# ---------- 2. 看采集状态 ----------
ST=$(adb shell "cat $OUTDIR/state.txt 2>/dev/null" | tr -d '\r')
if [ -n "$ST" ]; then
  STATUS=$(echo "$ST" | grep '^STATUS=' | cut -d= -f2)
  ELAPSED=$(echo "$ST" | grep '^ELAPSED=' | cut -d= -f2)
  echo "[状态] ${STATUS:-未知}（已采集 ${ELAPSED:-?} 秒）"
  if [ "$STATUS" = "RUNNING" ]; then
    echo "[提示] 采集仍在进行中，本次取的是『当前进度』的报告。"
    echo "       若还没开完车，可稍后再取一次，数据会累加更新。"
  fi
else
  echo "[提示] 未找到状态文件，可能尚未启动或已清理。"
fi

mkdir -p "$LOCAL"

# ---------- 3. 拉取各文件 ----------
adb pull "$OUTDIR/报告.txt"        "$LOCAL/" >/dev/null 2>&1
adb pull "$OUTDIR/事件现场.txt"    "$LOCAL/" >/dev/null 2>&1
adb pull "$OUTDIR/timeseries.csv"  "$LOCAL/" >/dev/null 2>&1
adb pull "$OUTDIR/state.txt"       "$LOCAL/" >/dev/null 2>&1
# 原始日志单独放，后面兜底分析要用
mkdir -p "$LOCAL/原始日志"
adb pull "$OUTDIR/full.log"        "$LOCAL/原始日志/" >/dev/null 2>&1

# ---------- 4. 输出结果（有报告就展示，没有就本地分析日志） ----------
if [ -f "$LOCAL/报告.txt" ]; then
  echo ""
  cat "$LOCAL/报告.txt"
else
  LOGF="$LOCAL/原始日志/full.log"
  if [ -f "$LOGF" ] && [ -s "$LOGF" ]; then
    echo ""
    echo "[提示] 车机端报告缺失，改用『本地日志分析』直接出结论。"
    echo ""

    # —— 就地分析，与车机端口径完全一致 ——
    cnt_e() { v=$(grep -ciE "$1" "$LOGF" 2>/dev/null); [ -z "$v" ] && v=0; echo "$v"; }
    cnt_f() { v=$(grep -c  "$1" "$LOGF" 2>/dev/null); [ -z "$v" ] && v=0; echo "$v"; }

    # 与车机端 scan_inc 完全同口径：覆盖镜像里全部 12 种真实错误字符串
    T_TIMEOUT=$(cnt_e 'wait ve interrupt timeout|wait ve time out|time out to wait decoder|decoder timeOut|mem sync idle bit too long')
    T_RESET=$(cnt_e 'resetDecoder|VeReset|VideoEngineReset|deinterlace process failed')
    T_NOBUF=$(cnt_e 'no free buffer|H264HoldFrameBuffer')
    T_DROP=$(cnt_e 'drop the stream|B frame is delayed|need find the I frame')
    T_NOFULL=$(cnt_f 'have no fullFrame')
    T_BUFWARN=$(cnt_f 'FrameBufferNum is')
    T_BADSLICE=$(cnt_f 'first slice of the frame is not 0')
    T_CEDE=$(cnt_e ' E cedarc ')
    LINES=$(wc -l < "$LOGF" 2>/dev/null); [ -z "$LINES" ] && LINES=0
    HARD=$((T_TIMEOUT + T_RESET + T_NOBUF + T_DROP))

    {
      echo "=========================================="
      echo "  车机解码监控报告（本地日志分析生成）"
      echo "=========================================="
      echo "日志行数: ${LINES}"
      echo "生成时间: $(date '+%Y-%m-%d %H:%M:%S')"
      echo ""
      echo "---------- 解码器状态判定 ----------"
      echo "ve中断超时      : ${T_TIMEOUT} 次"
      echo "解码器复位      : ${T_RESET} 次"
      echo "缓冲耗尽        : ${T_NOBUF} 次"
      echo "丢流(I帧缺失)   : ${T_DROP} 次"
      echo "--------------------------------"
      echo "解不过来错误合计: ${HARD} 次"
      echo "取不到完整帧    : ${T_NOFULL} 次（输入侧信号，非解码错误）"
      echo "帧头缺失(slice≠0): ${T_BADSLICE} 次 ← 花屏直接证据"
      echo "缓冲堆积警告    : ${T_BUFWARN} 次"
      echo "cedarc E级合计  : ${T_CEDE} 次（兜底，含上述各类，及未列举的新错误）"
      echo ""
      if [ "$HARD" -eq 0 ] && [ "$T_BADSLICE" -eq 0 ]; then
        echo "【结论】未出现任何『解不过来』错误。"
        echo "        解码器扛得住；若有花屏，指向输入数据流，非解码算力。"
      elif [ "$HARD" -eq 0 ]; then
        echo "【结论】没有『解不过来』错误，但有 ${T_BADSLICE} 次帧头缺失（slice 序号≠0）。"
        echo "        码流不完整：解码器收到半截帧，解出来就是花的。"
        echo "        查发送端与传输链路，不在车机解码算力。"
      else
        echo "【结论】检测到 ${HARD} 次『解不过来』相关错误。"
        echo "        解码端确有异常。"
      fi
    } | tee "$LOCAL/报告_本地分析.txt"

    # 附带错误行样本，便于人工核对
    ERR_SAMPLE=$(grep -inE 'timeout|reset|no free buffer|drop the stream|H264HoldFrameBuffer|first slice of the frame' "$LOGF" 2>/dev/null | tail -10)
    if [ -n "$ERR_SAMPLE" ]; then
      echo ""
      echo "===== 错误行样本（末10条）====="
      echo "$ERR_SAMPLE"
    fi
  else
    echo "[错误] 车机上既没有报告、也没有原始日志。以下是诊断信息："
    echo "---------- 诊断 ----------"
    echo "[目录内容]"
    adb shell "ls -la $OUTDIR/ 2>&1"
    echo "[采集进程]"
    RP=$(adb shell "sed -n 's/^PID=//p' $OUTDIR/state.txt 2>/dev/null" 2>/dev/null | tr -d '\r')
    if [ -n "$RP" ]; then
      adb shell "kill -0 $RP 2>/dev/null && echo 'PID $RP 存活' || echo 'PID $RP 已退出'" 2>&1
    else
      echo "state.txt 里没有 PID 记录"
    fi
    echo "[adb 身份]"
    adb shell "id 2>&1"
    exit 1
  fi
fi

# ---------- 5. CPU 概况 ----------
if [ -f "$LOCAL/timeseries.csv" ]; then
  echo ""
  echo "===== 解码进程CPU范围（判断是否软解）====="
  awk -F, 'NR>1 && $8!="NA" && $8!="" {if(min==""||$8+0<min)min=$8+0; if(max==""||$8+0>max)max=$8+0; n++} END{if(n>0) printf "CPU 最低 %.1f%% / 最高 %.1f%%（样本 %d）\n", min, max, n; else print "无有效CPU样本"}' "$LOCAL/timeseries.csv"
  echo "（个位数通常为硬解正常；长期几十% 可能退化软解）"
fi

echo ""
echo "===== 结果已保存 ====="
echo "目录: $LOCAL/"
ls -1 "$LOCAL/" 2>/dev/null | sed 's/^/  - /'

# ---------- 6. 清理车机残留 ----------
# 只有在确实取到报告或日志后才清理，避免误删唯一数据
if [ -f "$LOCAL/报告.txt" ] || [ -s "$LOCAL/原始日志/full.log" ]; then
  echo ""
  echo "===== 清理车机残留 ====="
  # 先杀进程再删目录：只删目录的话，logcat 会持着已删除文件的句柄继续写，
  # 空间不释放且 ps 里还占着一个进程。
  #
  # 这里必须写成 '[d]ecode_monitor.sh' 而不能写 decode_monitor.sh：
  # pkill -f 匹配的是完整命令行，而这条命令自身的命令行里就含 "pkill -f decode_monitor.sh"，
  # 于是 pkill 会把执行它的那个 sh -c 一起杀掉，后面的 rm -rf 根本没机会跑。
  # 用字符类 [d] 打断字面匹配，正则仍能命中真脚本，却不会命中自己。
  adb shell "pkill -f '[d]ecode_monitor.sh' 2>/dev/null; pkill -f '[l]ogcat.*[d]ecode_mon' 2>/dev/null; sleep 2; rm -rf $OUTDIR" 2>/dev/null
  adb shell "rm -f /data/local/tmp/decode_monitor.sh" 2>/dev/null
  # 删没删掉要实地确认，不能无脑报 OK
  if [ "$(adb shell "[ -d $OUTDIR ] && echo STILL" 2>/dev/null | tr -d '\r')" = "STILL" ]; then
    echo "[警告] 车机目录仍在，可能有进程占用未能删除。手动执行："
    echo "  adb shell \"pkill -f '[d]ecode_monitor.sh'; pkill -f '[l]ogcat.*[d]ecode_mon'; sleep 2; rm -rf $OUTDIR\""
    echo "  adb shell \"ls -la $OUTDIR\"   # 看还剩什么"
  else
    echo "[OK] 车机端已清理（本地结果保留）"
  fi
fi
