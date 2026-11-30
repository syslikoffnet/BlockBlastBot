# tg_tricks — API-трюки Telegram

Суть: сделать то, что **в официальном клиенте делать нельзя**, но по API
можно — так же, как `add_profile_video.py` ставит кружок вместо музыки в
профиль (`account.saveMusic` + `DocumentAttributeVideo(round_message)`).

> ⚠️ Только безобидные розыгрыши друзьям в личку. Никакого спама,
> массовых рассылок и адресатов, которые не ждут ответа.

## Установка

```bash
pip install kurigram        # форк pyrogram 2.2.x, импортируется как pyrogram
ffmpeg                      # тот же, что нужен для add_profile_video.py
```

Сессия по умолчанию **`profile_music`** — та же, что у
`add_profile_video.py`, поэтому **новый код подтверждения не нужен**.
Ключи API берутся из `--api-id/--api-hash`, env `TG_API_ID/TG_API_HASH`
или из `add_profile_video.py`, лежащего рядом.

```bash
python tricks/tg_tricks.py selftest   # офлайн: кодировщик волны против Java
```

## Трюки

| Команда | Что увидит адресат | Почему «не должно работать» |
|---|---|---|
| `wave` | Голосовое с волной-сердцем / кардиограммой | `DocumentAttributeAudio.waveform` — произвольные 5-бит байты; Android рисует их как есть (`SeekBarWaveform.java:251-279`, `:478-488`). Сервер валидации не проверяет — это доказывают и кружки: `MessageObject.java:12912-12916` подставляет 120 случайных байт, если атрибута нет. |
| `rounds` | N кружков подряд: открыл один — доигрывают все | Официально кружок — ручная запись по одному. Но `MediaController.java:2046` и `:2667` склеивают voice+round в авто-плейлист, поэтому 5 кружков после одного тапа проигрываются цепочкой (вопрос «а можно открыть не 1 кружок, а 5» — вот ответ). |
| `status` | «записывает кружок…» / «выбирает стикер…» вечность | `messages.setTyping` принимает любой `SendMessageAction`; клиент сам шлёт их по 4.5 с (`SendMessageRecordRoundAction` и др., TL-строки 606-627). Ручной луп = вечный статус. |
| `live` | Живая локация из любой точки мира, с радиусом «рядом» | Официальный клиент привязывает live-location к GPS устройства. `inputMediaGeoLive` принимает любой `InputGeoPoint` + `proximity_notification_radius` — включить уведомление «он рядом», хотя человек за 1000 км. |
| `swap` | Сообщение сменяет контент, когда его уже прочитали | В официальном UI у сообщения нельзя поменять медиа после отправки. В TL `editMessage` имеет `media:flags.14` (`telegram_api.tl:2723`) — сервер принимает замену. Работает и как «подмена после прочтения»: отправили фото — через N секунд стало видео. |
| `views` | Счётчик просмотров поста растёт | `messages.getMessagesViews(peer, id, increment)` (`telegram_api.tl:2711`) — официальный клиент шлёт его один раз при просмотре. Цикл с паузой = накрутка. |
| `mention` | Тап по @имени открывает профиль человека, которого нет в чате | Официальный клиент предлагает только участников. `inputMessageEntityMentionName` с `InputUser` (взятым через `resolve_peer`) упоминает кого угодно. |
| `link` | Превью страницы, хотя ссылки в тексте нет | Официально превью создаётся только если URL есть в тексте. `inputMediaWebPage` (`telegram_api.tl:73`) клеит превью к любому тексту. |
| `send` | Спойлер-размытие / самоуничтожение / «файл» на любом документе | UI предлагает эти флаги только для фото/видео. `inputMediaUploadedDocument` (`telegram_api.tl:62`) несёт `spoiler`, `ttl_seconds`, `force_file`, `nosound_video` для любого файла. |

## Примеры

```bash
# голосовое с сердцем (паттерн: heart | ecg | sine | noise | flat)
python tricks/tg_tricks.py wave rickroll/nggyu_voice.mp3 \
    --chat @friend --pattern heart --caption "услышь волной"

# только посмотреть волну, ничего не отправляя
python tricks/tg_tricks.py wave --preview --pattern ecg

# 5 кружков рикролла подряд: открывается один — играют все пять
python tricks/tg_tricks.py rounds "rickroll/Rick Astley - Never Gonna Give You Up.mp4" \
    --chat @friend --count 5

# вечный статус «записывает кружок…» на 10 минут
python tricks/tg_tricks.py status --chat @friend --action round --minutes 10

# живая локация на Эйфелеву башню + «рядом, если в радиусе 200 м»
python tricks/tg_tricks.py live 48.8566 2.3522 --chat @friend \
    --minutes 60 --alert 200

# подмена: отправить безобидное фото, через 12 с поменять на видео
python tricks/tg_tricks.py swap --chat @friend \
    --payload "rickroll/Rick Astley - Never Gonna Give You Up.mp4" \
    --innocent rickroll/cover.jpg --delay 12

# +50 просмотров посту канала
python tricks/tg_tricks.py views 123 --chat @mychannel --count 50

# упомянуть друга, которого нет в этом чате
python tricks/tg_tricks.py mention @friend --chat @club --text "жми сюда, {name}"

# превью ролика, хотя в тексте только «привет»
python tricks/tg_tricks.py link https://youtu.be/dQw4w9WgXcQ \
    --chat @friend --text "привет"

# спойлер на архив + самоуничтожение через 5 минут
python tricks/tg_tricks.py send archive.zip --chat @friend --spoiler --ttl 300
```

Все команды, кроме `selftest` и `--preview`, поддерживают `--dry-run`
(показать план без отправки).

## Что проверено, а что нет

- **Офлайн проверено здесь** (`selftest` + `--preview` + `--dry-run`):
  кодировщик волны — точная обратная операция к Java-декодеру
  `SeekBarWaveform.java:271-279` (roundtrip n = 1…59, 100, 160, 192, 200);
  рендер баров — портация `calculateHeights` (`:245-290`); все TL-вызовы
  сверены со схемой `telegram_api.tl` и сигнатурами kurigram 2.2.28.
- **Живой запуск не выполнялся** (нет активной сессии входа) — если сервер
  отклонит что-то из `swap`/`live`/`send`, скрипт печатает причину, и это
  отдельный TL-флаг, который стоит убрать. Флуд-лимиты соблюдаются
  (паузы в `status`, `views`), но не тестируются в цикле.

## Безопасность

- `*.session` — ключ доступа к аккаунту. Не коммитьте и не пересылайте.
  (В `.gitignore` добавлено правило `*.session`.)
- Трюки с `live`, `views`, `swap` заметны адресату — используйте только
  с теми, кто оценит шутку.
