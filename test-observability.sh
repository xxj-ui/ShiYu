#!/bin/bash
# 可观测性冒烟测试：发一次聊天请求，检查 X-Request-ID 响应头 + Prometheus 自定义指标，
# 最后提示需要人工到应用日志里核对哪些字段。
#
# 前置条件：
#   1. 应用已启动（端口 10010，context-path /api）
#   2. RAG 增量入库已完成（启动后约 1~3 分钟），否则 /chat 会阻塞
# 可用 BASE_URL 覆盖目标地址，例如：
#   BASE_URL=http://localhost:10010/api ./test-observability.sh
#
# 临时文件为什么放 target/ 且用相对文件名：
#   本机 git-bash 里的 curl 是原生 Windows 程序，既不能识别 MSYS 的 /tmp，
#   也不能识别 /d/xxx 这种 MSYS 路径 —— 传了会直接 curl 报 000 连不上。
#   所以先 cd 到 target/，只给相对文件名。target/ 已被 gitignore。

BASE_URL="${BASE_URL:-http://localhost:10010/api}"
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
TMP_DIR="$SCRIPT_DIR/target"
mkdir -p "$TMP_DIR"

HEADERS_FILE="obs-headers.tmp"
BODY_FILE="obs-body.tmp"
cd "$TMP_DIR" || exit 1
trap 'rm -f "$HEADERS_FILE" "$BODY_FILE"' EXIT

echo "=== 可观测性测试 ==="
echo "目标: $BASE_URL"
echo ""

# 1. 测试聊天接口
echo "1. 发送测试请求..."
HTTP_CODE=$(curl -s -X POST "$BASE_URL/chat" \
  -H "Content-Type: application/json" \
  -d '{
    "userId": 1001,
    "sessionId": 2001,
    "prompt": "你好"
  }' \
  -D "$HEADERS_FILE" -o "$BODY_FILE" -w '%{http_code}' --max-time 120)

echo "HTTP 状态码: $HTTP_CODE"
grep -i '^X-Request-ID:' "$HEADERS_FILE" \
  || echo "  [警告] 响应头里没有 X-Request-ID，检查 ObservabilityInterceptor 是否生效"
echo ""
echo "响应正文（前 300 字符）:"
head -c 300 "$BODY_FILE"
echo ""
echo ""

# 2. 查看 Prometheus 指标
#    ai_model_* 来自 Monitor/AiModelMetricsCollector（由 ChatModelListener 驱动），
#    rag_retrieval_* 来自 rag/ReRankingContentRetriever 里调用的 RagMetricsCollector。
#    Micrometer 是懒注册：请求没走到对应代码路径，就一个指标都不会出现。
echo "2. 查看 Prometheus 指标..."
METRICS=$(curl -s --max-time 30 "$BASE_URL/actuator/prometheus")
CUSTOM_LINES=$(printf '%s' "$METRICS" | grep -cE '^(ai_model_|rag_retrieval_)')

if [ "$CUSTOM_LINES" -eq 0 ]; then
  echo "  [警告] 没抓到 ai_model_* / rag_retrieval_* 指标：模型和检索都没被成功跑到，或 actuator 未暴露"
else
  echo "  命中 $CUSTOM_LINES 行自定义指标："
  printf '%s' "$METRICS" | grep -E '^(ai_model_|rag_retrieval_)' | head -20
fi

echo ""
echo "=== 测试完成 ==="
echo ""
echo "请检查应用日志，确认包含以下信息："
echo "  - request_id"
echo "  - session_id=2001"
echo "  - user_id=1001"
echo "  - [LLM_REQUEST]"
echo "  - [LLM_RESPONSE] SUCCESS"
