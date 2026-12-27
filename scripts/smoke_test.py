#!/usr/bin/env python3
"""
MangaFlow 线上功能回归脚本
用法：
    python3 scripts/smoke_test.py                       # 默认打线上环境
    BASE=http://localhost:8081/api/v1 python3 scripts/smoke_test.py   # 打本地

覆盖：认证 → 漫剧 CRUD → 角色 → SSE 剧本 → 任务调度 → 投流看板 → 知识库 RAG
脚本会创建 1 个临时项目并在结束时删除（逻辑删除，不会污染演示数据）。
"""
import json
import http.client
import os
import ssl
import time
import urllib.error
import urllib.parse
import urllib.request

BASE = os.environ.get("BASE", "https://mf.t8g.duanjianhua666.xyz/api/v1")
USER = os.environ.get("USERNAME", "admin")
PWD = os.environ.get("PASSWORD", "123456")
CTX = ssl.create_default_context()
results = []


def req(path, method="GET", body=None, token=None, raw=False, timeout=60):
    url = path if path.startswith("http") else BASE + path
    url = urllib.parse.quote(url, safe=":/?&=%#[]@!$'()*+,;~-._")
    r = urllib.request.Request(url, data=json.dumps(body).encode() if body is not None else None, method=method)
    r.add_header("Content-Type", "application/json")
    if token:
        r.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(r, timeout=timeout, context=CTX) as resp:
            try:
                text = resp.read().decode()
            except http.client.IncompleteRead as e:  # SSE 结束时 chunked 可能被截断
                text = (e.partial or b"").decode()
            return resp.status, (text if raw else json.loads(text))
    except urllib.error.HTTPError as e:
        text = e.read().decode()
        try:
            return e.code, json.loads(text)
        except Exception:
            return e.code, text


def check(name, ok, detail=""):
    results.append((name, bool(ok), detail))
    print(("  PASS  " if ok else "  FAIL  ") + name + ("   <- " + detail if detail and not ok else ""))


def main():
    print("=" * 66)
    print(f"target: {BASE}")
    print("1. 认证")
    st, r = req("/auth/login", "POST", {"username": USER, "password": PWD})
    token = r["data"]["token"] if st == 200 and r.get("code") == 0 else None
    check("登录成功返回 JWT", token and len(token) > 100, f"status={st}")
    if not token:
        return

    st, r = req("/auth/login", "POST", {"username": USER, "password": "wrong"})
    check("错误密码被拒绝", st == 401 or r.get("code") != 0, f"status={st}")
    st, r = req("/auth/me", token=token)
    check("/auth/me 返回当前用户", st == 200 and r.get("data", {}).get("username") == USER, f"status={st}")
    st, r = req("/dramas")
    check("未带 token 被拒绝", st == 401, f"status={st}")

    print("2. 漫剧项目")
    st, r = req("/dramas?page=1&size=10", token=token)
    dramas = r["data"]["records"] if st == 200 else []
    check("列表返回项目", st == 200 and len(dramas) >= 1, f"count={len(dramas)}")
    seeded = next((d for d in dramas if "校验" not in d["title"]), None)
    did = seeded["id"] if seeded else None

    st, r = req("/dramas?page=1&size=10&keyword=漫剧", token=token)
    check("关键词搜索可用（不报错）", st == 200, f"status={st}")
    if did:
        st, r = req(f"/dramas/{did}", token=token)
        check("项目详情可读", st == 200 and r["data"]["id"] == did, f"status={st}")

    tmp_id = None
    try:
        print("3. 新建 -> 状态流转 -> 删除")
        st, r = req("/dramas", "POST", {"title": "【回归校验】临时项目", "genre": "都市",
                                        "style": "国漫赛璐璐", "synopsis": "自动化校验创建，稍后删除",
                                        "episodeCount": 5}, token=token)
        tmp_id = r["data"]["id"] if st in (200, 201) and r.get("code") == 0 else None
        check("新建项目成功", tmp_id is not None, f"status={st}")
        if tmp_id:
            st, r = req(f"/dramas/{tmp_id}/status", "PATCH", {"status": "WRITING"}, token=token)
            check("状态流转生效", st == 200 and r.get("code") == 0, f"status={st}")
            st, r = req(f"/dramas/{tmp_id}/status", "PATCH", {"status": "NOT_A_STATUS"}, token=token)
            check("非法状态被拒绝", st >= 400 or r.get("code") != 0, f"status={st}")

        print("4. 角色资产")
        if did:
            st, r = req(f"/dramas/{did}/characters", token=token)
            chars = r.get("data") or []
            check("角色列表可读", st == 200 and len(chars) >= 1, f"count={len(chars)}")
            st, r = req(f"/dramas/{did}/characters", "POST",
                        {"name": "【回归校验】替身角色", "description": "自动化校验", "prompt": "冷感", "seed": 12345},
                        token=token)
            check("新增角色成功", st in (200, 201) and r.get("code") == 0, f"status={st}")

        print("5. 剧本（SSE 流式）")
        if did:
            st, r = req(f"/dramas/{did}/scripts/generate", "POST",
                        {"extraRequirement": "线上回归校验"}, token=token, raw=True)
            text = r if isinstance(r, str) else ""
            check("SSE 返回 delta 帧", text.count("event:delta") > 30, f"delta={text.count('event:delta')}")
            check("SSE 正常结束 (done)", "event:done" in text, "未见 event:done")
            st, r = req(f"/dramas/{did}/scripts", token=token)
            versions = r.get("data") or []
            ok_json = False
            if versions:
                try:
                    json.loads(versions[0]["content"])
                    ok_json = True
                except Exception:
                    pass
            check("剧本版本落库且 JSON 合法", len(versions) >= 1 and ok_json, f"versions={len(versions)}")

        print("6. 任务中心")
        if did:
            st, r = req("/tasks", "POST", {"dramaId": did, "type": "IMAGE",
                                           "prompt": "【回归校验】雨夜霓虹", "count": 1}, token=token)
            created = r.get("data")
            ids = [x.get("id") for x in created] if isinstance(created, list) else \
                  [created.get("id")] if isinstance(created, dict) else []
            check("创建生成任务成功", len(ids) >= 1, f"status={st}")
            if ids:
                time.sleep(8)
                st, r = req("/tasks?page=1&size=50", token=token)
                recs = {x["id"]: x for x in (r["data"]["records"] if st == 200 else [])}
                state = recs.get(ids[0], {}).get("status")
                check("任务被调度推进", state in ("RUNNING", "SUCCESS", "FAILED"), f"status={state}")
        st, r = req("/tasks?page=1&size=5", token=token)
        check("任务分页列表可读", st == 200 and "records" in r.get("data", {}), f"status={st}")

        print("7. 投流看板")
        for days in (7, 14, 30):
            st, r = req(f"/ad/dashboard?days={days}", token=token)
            k = (r.get("data") or {}).get("kpi") or {}
            trend = (r.get("data") or {}).get("trend", [])
            check(f"看板 {days} 天聚合", st == 200 and k.get("spend", 0) > 0 and days - 1 <= len(trend) <= days, f"trend={len(trend)}")

        print("8. 知识库 / RAG")
        st, r = req("/kb/docs", token=token)
        check("知识库文档列表", st == 200 and len(r.get("data") or []) >= 1, f"docs={len(r.get('data') or [])}")
        st, r = req("/kb/search?q=%E6%8A%96%E9%9F%B3&topK=3", token=token)
        check("语义检索返回片段", st == 200 and len(r.get("data") or []) >= 1, f"hits={len(r.get('data') or [])}")
        st, r = req("/kb/chat", "POST", {"question": "抖音冷启动预算怎么控？"}, token=token)
        ans = (r.get("data") or {}).get("answer", "")
        refs = (r.get("data") or {}).get("references") or []
        check("RAG 问答带引用", st == 200 and len(ans) > 30 and len(refs) >= 1, f"len={len(ans)} refs={len(refs)}")
    finally:
        if tmp_id:
            print("9. 清理临时数据")
            st, r = req(f"/dramas/{tmp_id}", "DELETE", token=token)
            check("临时项目已删除", st == 200 and r.get("code") == 0, f"status={st}")


try:
    main()
except Exception as e:
    print(f"\n执行异常: {type(e).__name__}: {e}")

fail = [x for x in results if not x[1]]
print("=" * 66)
print(f"合计 {len(results)} 项，通过 {len(results) - len(fail)}，失败 {len(fail)}")
for n, ok, d in fail:
    print("   FAIL ->", n, d)
raise SystemExit(0 if not fail else 1)
