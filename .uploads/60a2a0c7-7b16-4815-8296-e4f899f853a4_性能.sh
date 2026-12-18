#!/data/data/com.termux/files/usr/bin/bash

echo "请选择记录时间："
echo "1) 5分钟"
echo "2) 10分钟"
echo "3) 60分钟"

read -p "输入选项 (1/2/3): " choice

case $choice in
    1)
        duration=300
        folder="5"
        ;;
    2)
        duration=600
        folder="10"
        ;;
    3)
        duration=3600
        folder="60"
        ;;
    *)
        echo "输入错误"
        exit 1
        ;;
esac

output_dir="/storage/emulated/0/5/$folder"

# 检查目录
if [ ! -d "$output_dir" ]; then
    echo "目录不存在，正在创建: $output_dir"
    mkdir -p "$output_dir"
fi

# 检查adb连接
adb get-state 1>/dev/null 2>&1
if [ $? -ne 0 ]; then
    echo "ADB 未连接车机"
    exit 1
fi

timestamp=$(date +"%Y%m%d_%H%M%S")
output_file="$output_dir/top_log_$timestamp.txt"

echo "开始记录车机 top 数据..."
echo "保存位置: $output_file"
echo "记录时间: $duration 秒"

start_time=$(date +%s)

while true
do
    now=$(date +%s)
    elapsed=$((now - start_time))

    if [ $elapsed -ge $duration ]; then
        echo "记录完成"
        break
    fi

    echo "==============================" >> "$output_file"
    echo "时间: $(date)" >> "$output_file"

    adb shell top -n 1 >> "$output_file"

    sleep 5
done

echo "日志保存完成: $output_file"