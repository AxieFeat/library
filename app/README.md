# Библиотека — запуск

Нужны **JDK 21** и **Docker Desktop** (Docker Compose, Linux-контейнеры). Откройте терминал в папке `app`.

## 1. Запуск сервисов

При первом запуске создайте файл `.env` на основе `.env.example` и укажите два пароля. В PowerShell это можно сделать одной командой (существующий файл не изменяется):

```powershell
if (-not (Test-Path .env)) {
    @(
        "CATALOG_PASSWORD=$([guid]::NewGuid().ToString('N'))"
        "CIRCULATION_PASSWORD=$([guid]::NewGuid().ToString('N'))"
    ) | Set-Content -Encoding ascii .env
}
docker compose up -d --build --wait
```

Если базы уже существуют, используйте прежний `.env` с их паролями. Каталог будет доступен на `localhost:8081`, сервис выдачи — на `localhost:8082`.

## 2. Запуск клиента

В комплекте для Windows уже есть `desktop/build/libs/library-client.jar`. Из каталога `app` его можно запустить командой `java -jar desktop/build/libs/library-client.jar`.

Для запуска из исходников используйте Gradle Wrapper.

```powershell
.\gradlew.bat :desktop:run
```

## 3. Сборка клиента в JAR

```powershell
.\gradlew.bat :desktop:fatJar
```

Готовый файл — `desktop/build/libs/library-client.jar`. Открывайте двойным кликом (при установленной Java 21 и настроенной ассоциации `.jar`) или командой:

```powershell
java -jar desktop/build/libs/library-client.jar
```

Адреса сервисов можно переопределить флагами запуска:

```powershell
java -jar desktop/build/libs/library-client.jar --catalog-url=http://192.168.1.10:8081 --circulation-url=http://192.168.1.10:8082
```

Флаги имеют приоритет над переменными `CATALOG_URL` и `CIRCULATION_URL`. Без них используются локальные адреса.

JAR содержит все зависимости, включая JavaFX для ОС, на которой он был собран. На Linux/macOS используйте `./gradlew` вместо `gradlew.bat`.

## 4. Остановка сервисов

```powershell
docker compose stop
```

Данные сохраняются. Для обновления сервисов снова выполните `docker compose up -d --build --wait`.
