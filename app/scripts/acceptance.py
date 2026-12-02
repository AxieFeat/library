"""Приёмка на выделенной учебной БД. Создаёт уникальную карточку и экземпляр, сохраняет историю."""
from concurrent.futures import ThreadPoolExecutor
from datetime import date, timedelta
from uuid import uuid4
from urllib.parse import quote
from urllib.request import urlopen
from client import CAT, CIRC, call


def check(label, condition):
    if not condition:
        raise AssertionError(label)
    print("PASS", label)


def main():
    for base in (CAT, CIRC):
        check("Готовность " + base, call(base, "GET", "/health")["status"] == "UP")
        check("OpenAPI " + base, bool(call(base, "GET", "/v3/api-docs")["paths"]))
        with urlopen(base + "/swagger-ui/index.html", timeout=5) as reply:
            check("Swagger UI " + base, reply.status == 200 and b"swagger" in reply.read().lower())
    tag = uuid4().hex[:10]
    fields = dict(title="Проверка " + tag, author="Редактор", genre="Опыт")
    call(CAT, "POST", "/books", dict(fields, title=" "), 400)
    book = call(CAT, "POST", "/books", fields, 201)
    bid = book["id"]
    check("Поиск кириллицы и фильтр жанра", any(x["id"] == bid for x in call(
        CAT, "GET", "/books?q=" + quote(fields["title"].upper()) + "&genre=" + quote("опыт"))))
    edit = dict(details=dict(fields, title=fields["title"] + " II"), version=0)
    updated = call(CAT, "PUT", f"/books/{bid}", edit)
    call(CAT, "PUT", f"/books/{bid}", edit, 409)
    check("Изменение с контролем версии", updated["version"] == 1)
    call(CIRC, "POST", "/copies", dict(bookId=9223372036854775807, inventory=tag), 404)
    reg = dict(bookId=bid, inventory=tag)
    copy = call(CIRC, "POST", "/copies", reg, 201)
    call(CIRC, "POST", "/copies", reg, 409)
    loan = dict(copyId=copy["id"], ticket="ТЕСТ", dueOn=str(date.today()+timedelta(days=7)))
    call(CIRC, "POST", "/loans", dict(loan, dueOn=str(date.today()-timedelta(days=1))), 400)
    before = call(CIRC, "GET", "/stock")
    def race(_):
        result = call(CIRC, "POST", "/loans", loan, (201, 409))
        return None if result.get("status") == 409 else result
    with ThreadPoolExecutor(max_workers=2) as pool:
        results = list(pool.map(race, (1, 2)))
    check("Две одновременные выдачи: одна 201 и одна 409", sum(r is not None for r in results) == 1)
    lid = next(r["id"] for r in results if r)
    check("Счётчик доступности уменьшился на единицу", call(CIRC,"GET","/stock")["available"] == before["available"]-1)
    call(CAT, "POST", f"/books/{bid}/archive?version=1")
    check("Архив и обычный поиск", not call(CAT,"GET","/books?q="+tag)
          and any(b["id"]==bid for b in call(CAT,"GET","/books?archived=true&q="+tag)))
    call(CIRC, "POST", "/copies", dict(bookId=bid, inventory=tag+"x"), 409)
    result = call(CIRC, "POST", f"/loans/{lid}/return")
    call(CIRC, "POST", f"/loans/{lid}/return", expected=409)
    history = call(CIRC, "GET", f"/loans?copyId={copy['id']}")
    check("Возврат после архивации сохраняет историю и восстанавливает остаток",
          result["returnedOn"] is not None and len(history)==1 and history[0]["id"]==lid
          and call(CIRC,"GET","/stock") == before)
    print("Карточка для проверки после перезапуска:", bid, "экземпляр:", copy["id"], "выдача:", lid)


if __name__ == "__main__":
    main()
