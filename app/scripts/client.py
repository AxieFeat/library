"""HTTP-клиент для демонстрационного наполнения и приёмочной проверки."""
import json
import os
from urllib.error import HTTPError
from urllib.request import Request, urlopen

CAT = os.getenv("CATALOG_URL", "http://127.0.0.1:8081")
CIRC = os.getenv("CIRCULATION_URL", "http://127.0.0.1:8082")


def call(base, method, path, body=None, expected=200):
    data = None if body is None else json.dumps(body, ensure_ascii=False).encode("utf-8")
    headers = {"Accept": "application/json, application/problem+json", "Content-Type": "application/json"}
    request = Request(base + path, data=data, headers=headers, method=method)
    try:
        with urlopen(request, timeout=9) as reply:
            status, content = reply.status, reply.read()
    except HTTPError as exc:
        status, content = exc.code, exc.read()
    result = json.loads(content) if content else None
    allowed = expected if isinstance(expected, tuple) else (expected,)
    if status not in allowed:
        raise AssertionError(f"{method} {path}: ожидался HTTP {expected}, получен {status}, {result}")
    if status >= 400 and (result.get("status") != status or not result.get("detail")):
        raise AssertionError(f"Некорректное тело ошибки: {result}")
    return result
