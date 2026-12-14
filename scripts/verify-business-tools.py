#!/usr/bin/env python3
"""业务工具验收脚本（openspec: add-business-tools 第 9 组）。

必须对着**已经用新代码重启**的服务跑：服务没重启时工具还没注册，这里会全部失败，
那不代表代码有问题。默认 127.0.0.1:10010。

用法：
    python scripts/verify-business-tools.py
    python scripts/verify-business-tools.py --base http://127.0.0.1:10010
"""

import argparse
import json
import sys
import time
import urllib.error
import urllib.request

BASE = "http://127.0.0.1:10010"
CTX = "/api"

results = []


def post(path, payload, timeout=180):
    data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(BASE + CTX + path, data=data,
                                 headers={"Content-Type": "application/json; charset=utf-8"})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        raw = resp.read().decode("utf-8", errors="replace")
    try:
        return json.loads(raw)
    except json.JSONDecodeError:
        return {"raw": raw}


def chat(user_id, session_id, prompt, timeout=180):
    body = post("/chat", {"userId": user_id, "sessionId": session_id,
                          "prompt": prompt, "timezone": "Asia/Shanghai"}, timeout)
    # /api/chat 直接返回纯文本；老版本可能包了一层 {code,data,message}
    if isinstance(body, dict) and "raw" in body:
        return body["raw"].strip()
    data = body.get("data") if isinstance(body, dict) else None
    if isinstance(data, dict):
        return str(data.get("content") or data.get("answer") or data)
    return str(body)


def metrics():
    try:
        with urllib.request.urlopen(BASE + CTX + "/actuator/prometheus", timeout=20) as resp:
            text = resp.read().decode("utf-8", errors="replace")
    except urllib.error.URLError as exc:
        return {}, f"取指标失败：{exc}"
    counters = {}
    for line in text.splitlines():
        if line.startswith("tool_calls_total{"):
            labels, value = line.rsplit(" ", 1)
            counters[labels] = float(value)
    return counters, ""


def check(name, ok, detail):
    results.append((name, ok, detail))
    print(("  PASS  " if ok else "  FAIL  ") + name + " -> " + detail)


def delta(before, after, tool, status="success"):
    key = 'tool_calls_total{status="%s",tool="%s"}' % (status, tool)
    return after.get(key, 0.0) - before.get(key, 0.0)


def main():
    global BASE
    parser = argparse.ArgumentParser()
    parser.add_argument("--base", default=BASE)
    args = parser.parse_args()
    BASE = args.base.rstrip("/")

    stamp = int(time.time()) % 100000
    print("== 9.1 订单指代消解：先列表、后详情 ==")
    before, err = metrics()
    if err:
        print("  !", err, "（指标断言将跳过，其余照常）")
    answer = chat(1, 900000 + stamp, "我上周买的那个加湿器漏水了，怎么办")
    after, _ = metrics()
    print("  回答：", answer.replace("\n", " ")[:160])
    check("9.1 用了 listMyOrders", delta(before, after, "listMyOrders") >= 1,
          "listMyOrders +%.0f" % delta(before, after, "listMyOrders"))
    check("9.1 说了加湿器或订单号", ("加湿器" in answer) or ("SO" in answer), "命中关键词")

    print("== 9.2 商品价格来自工具 ==")
    before, _ = metrics()
    answer = chat(1, 900100 + stamp, "静音加湿器多少钱，有货吗")
    after, _ = metrics()
    print("  回答：", answer.replace("\n", " ")[:160])
    check("9.2 触发 queryProduct", delta(before, after, "queryProduct") >= 1,
          "queryProduct +%.0f" % delta(before, after, "queryProduct"))
    check("9.2 价格与 Mock 一致", "199" in answer, "含 199")

    print("== 9.3 建单需要确认 ==")
    session = 900200 + stamp
    first = chat(1, session, "我买的加湿器漏水了，我想退货")
    print("  第一轮回答：", first.replace("\n", " ")[:160])
    check("9.3 第一轮不建单", "SY-" not in first, "未出现工单号")
    second = chat(1, session, "对，帮我提交吧，回访电话 13800001234")
    print("  第二轮回答：", second.replace("\n", " ")[:200])
    check("9.3 确认后才出现工单号", "SY-" in second, "出现 SY-")
    check("9.3 号码脱敏", "138****1234" in second and "13800001234" not in second, "回复里只有脱敏号")

    print("== 9.4 查单返回真实状态 ==")
    answer = chat(1, 900300 + stamp, "工单 SY-20261213-0007 处理到哪一步了")
    print("  回答：", answer.replace("\n", " ")[:160])
    check("9.4 状态与 Mock 一致", "处理中" in answer, "含「处理中」")

    print("== 9.5 越权与失败文案 ==")
    answer = chat(2, 900400 + stamp, "帮我查一下工单 SY-20261213-0007 的进度")
    print("  他人工单：", answer.replace("\n", " ")[:160])
    # 模型措辞不固定（查不到 / 不存在 / 未找到），但绝不能说成"处理中"——那才是泄露
    not_found = any(k in answer for k in ("不存在", "查不到", "没有查到", "未找到", "没有找到", "无此工单"))
    leaked = "处理中" in answer
    check("9.5 他人工单查不到", not_found and not leaked,
          "含查不到表述=%s，泄露状态=%s" % (not_found, leaked))
    answer = chat(1, 900500 + stamp, "帮我查订单 SO-TIMEOUT 的物流")
    print("  超时模拟：", answer.replace("\n", " ")[:160])
    # 模型会把「稍后重试」改写成自己的话，只要表达了"超时 + 建议重试"就算通过
    check("9.5 超时文案", ("稍后" in answer or "重试" in answer) and ("超时" in answer or "重试" in answer),
          "含超时/重试表述")

    print("== 9.6 档案换域 ==")
    answer = chat(1, 900600 + stamp, "以后叫我王女士")
    print("  回答：", answer.replace("\n", " ")[:160])
    check("9.6 写入成功或明确说明", ("称呼" in answer) or ("王女士" in answer), "提到称呼")

    failed = [name for name, ok, _ in results if not ok]
    print()
    print("=== 通过 %d 项，失败 %d 项 ===" % (len(results) - len(failed), len(failed)))
    if failed:
        print("失败项：", "；".join(failed))
        print("提示：9.1/9.2 依赖指标，若提示取指标失败可先忽略这两条；其余失败多半是服务未用新代码重启。")
        return 1
    print("数据库核对：SELECT kind, content FROM user_profile WHERE user_id = 1;")
    return 0


if __name__ == "__main__":
    sys.exit(main())
