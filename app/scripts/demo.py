"""Заполняет демонстрационную базу через публичные REST-контракты."""
from datetime import date, timedelta
from urllib.parse import quote
from client import CAT, CIRC, call

TITLES = [
    ("Белые ночи", "Фёдор Достоевский", "Повесть", ["БН-001", "БН-002", "БН-003"]),
    ("Гранатовый браслет", "Александр Куприн", "Повесть", ["ГБ-001", "ГБ-002"]),
    ("Капитанская дочка", "Александр Пушкин", "Роман", ["КД-001", "КД-002"]),
    ("Человек в футляре", "Антон Чехов", "Рассказ", ["ЧФ-001"]),
]


def seed():
    for title, author, genre, codes in TITLES:
        found = call(CAT, "GET", "/books?q=" + quote(title))
        book = next((b for b in found if b["title"] == title and b["author"] == author), None)
        if book is None:
            book = call(CAT, "POST", "/books", dict(title=title, author=author, genre=genre), 201)
        copies = call(CIRC, "GET", f"/copies?bookId={book['id']}")
        existing = {c["inventory"] for c in copies}
        for code in codes:
            if code in existing:
                continue
            copy = call(CIRC, "POST", "/copies", dict(bookId=book["id"], inventory=code), 201)
            if code in ("БН-001", "ГБ-002"):
                loan = call(CIRC, "POST", "/loans", dict(copyId=copy["id"], ticket="ЧБ-204",
                            dueOn=str(date.today() + timedelta(days=14))), 201)
                if code == "БН-001":
                    call(CIRC, "POST", f"/loans/{loan['id']}/return")
    print(call(CIRC, "GET", "/stock"))


if __name__ == "__main__":
    seed()
