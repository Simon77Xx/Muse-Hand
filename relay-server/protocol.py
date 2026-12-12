"""Closed task vocabulary. Never interpret user or screen text as an action."""
import re
import os

APPS = {
    "inspect": {"com.hpbr.bosszhipin", "com.shixiseng.activity", "com.taou.maimai"},
    "cart": {"com.taobao.taobao", "com.sankuai.meituan"},
    "draft": {"com.xingin.xhs", "com.google.android.keep", "com.miui.notes"},
}
FIELDS = {"inspect": set(), "cart": {"product", "max_fen"}, "draft": {"text", "field"}}
APPS["peek"] = APPS["inspect"].copy()
FIELDS["peek"] = set()
if os.getenv("MUSE_HAND_LAB") == "1":
    for packages in APPS.values():
        packages.add("dev.muse.practice")
SENSITIVE = re.compile(
    r"密码|口令|验证码|校验码|动态码|人脸|身份证|银行卡|安全码|pass(word|code)|\botp\b|"
    r"(?:\d[\s-]*){4,}|[\x00-\x09\x0b-\x1f\u202a-\u202e\u2066-\u2069]", re.I
)
ACTIONS = {"open_app", "wait", "tap", "input_text", "swipe", "back"}
REASONS = {
    "inspected", "cart_verified", "draft_verified", "not_allowed", "rejected",
    "takeover", "timeout", "wrong_app", "sensitive", "not_found", "ambiguous",
    "action_failed", "not_verified", "price_mismatch", "step_limit", "disconnected",
    "network", "unavailable", "page_changed", "cancelled", "pending_review",
}
SUCCESS = dict(peek="observed", inspect="inspected", cart="cart_verified", draft="draft_verified")
REASONS.update(SUCCESS.values())


def clean(s, limit):
    return (type(s) is str and 0 < len(s) <= limit and s.strip() == s
            and not SENSITIVE.search(s) and not any(0xD800 <= ord(c) <= 0xDFFF for c in s))


def validate(j):
    if not isinstance(j, dict):
        return False
    k, app = j.get("kind"), j.get("app")
    if type(k) is not str or type(app) is not str or app not in APPS.get(k, ()):
        return False
    if set(j) != {"kind", "app"} | FIELDS[k]:
        return False
    if k == "draft":
        return clean(j["text"], 500) and clean(j["field"], 40)
    if k == "cart":
        return (clean(j["product"], 60) and type(j["max_fen"]) is int
                and 0 < j["max_fen"] <= 1000000)
    return True
