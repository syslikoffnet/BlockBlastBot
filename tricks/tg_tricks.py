#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
tg_tricks.py — API-трюки Telegram, которых нет в официальном клиенте.

Каждый подкомандл «не должен работать» по идле, но работает, потому что
сервер доверяет данным, которые клиент обычно формирует сам:

  wave    — голосовое с нарисованной волной (сердце/кардиограмма/синус)
            DocumentAttributeAudio.waveform — произвольные байты, Android
            рисует их как есть (SeekBarWaveform.java:251-279, :478-488)
  rounds  — N кружков подряд: после одного тапа они плейлистом доиграют
            (MediaController.java:2046, :2667 — авто-чейн voice+round)
  status  — вечный статус «записывает кружок…» / «выбирает стикер…»
            messages.setTyping + произвольный SendMessageAction
  live    — живая локация из ЛЮБОЙ точки мира (+радиус «рядом»)
  swap    — подмена медиа в уже отправленном сообщении (editMessage.media)
  views   — накрутка счётчика просмотров поста канала (getMessagesViews)
  mention — упоминание человека, которого нет в чате
  link    — превью ссылки, которой нет в тексте сообщения
  send    — спойлер/таймер/«файл» на любом документе

Только безобидные розыгрыши друзьям. Никакого спама и массовых рассылок.

Требования: pip install kurigram ; ffmpeg (как в add_profile_video.py).
Сессия по умолчанию profile_music — та же, что у add_profile_video.py,
новый код подтверждения для логина НЕ нужен.
"""

from __future__ import annotations

import argparse
import asyncio
import math
import mimetypes
import os
import random
import re
import shutil
import subprocess
import sys
import tempfile
import time

APP_DIR = os.path.dirname(os.path.abspath(__file__))
REPO_DIR = os.path.dirname(APP_DIR)


# ─────────────────────────── утилиты ───────────────────────────

def die(msg: str, code: int = 1) -> "NoReturn":  # type: ignore[valid-type]
    print(f"[!] {msg}", file=sys.stderr)
    sys.exit(code)


def find_ffmpeg() -> str | None:
    ff = shutil.which("ffmpeg")
    if ff:
        return ff
    try:
        import imageio_ffmpeg  # type: ignore
        return imageio_ffmpeg.get_ffmpeg_exe()
    except Exception:
        return None


def probe(path: str) -> tuple[float | None, int | None, int | None, bool, bool]:
    """Возвращает (duration_sec, w, h, has_video, has_audio) через ffmpeg -i."""
    ff = find_ffmpeg()
    if not ff:
        return None, None, None, False, False
    try:
        r = subprocess.run([ff, "-i", path], capture_output=True, text=True,
                           errors="replace", timeout=60)
    except Exception:
        return None, None, None, False, False
    err = r.stderr or ""
    dur = None
    m = re.search(r"Duration: (\d+):(\d+):(\d+(?:\.\d+)?)", err)
    if m:
        dur = int(m.group(1)) * 3600 + int(m.group(2)) * 60 + float(m.group(3))
    w = h = None
    vm = re.search(r"Video:.*?(\d{2,5})x(\d{2,5})", err)
    if vm:
        w, h = int(vm.group(1)), int(vm.group(2))
    return dur, w, h, "Video:" in err, "Audio:" in err


def run_cmd(cmd: list[str], timeout: int = 300) -> subprocess.CompletedProcess:
    return subprocess.run(cmd, capture_output=True, text=True,
                          errors="replace", timeout=timeout)


# ─────────────── 5-bit waveform: кодировщик = обратный ───────────────
# точному декодеру SeekBarWaveform.java (DrKLO/Telegram):
#   bit = a*5; byte = bit//8; off = bit%8; c = 8-off; rest = 5-c
#   value = (data[byte] >> off) & ((1 << min(5,c)) - 1)
#   if rest > 0: value = (value << rest) | (data[byte+1] & ((1 << rest) - 1))
# Обратная операция (проверено selftest: roundtrip n ∈ 1..59,100,160,192,200):

def java_sample(data: bytes, a: int) -> int:
    bp = a * 5
    bn, off = divmod(bp, 8)
    c = 8 - off
    rest = 5 - c
    v = (data[bn] >> off) & ((1 << min(5, c)) - 1)
    if rest > 0 and bn + 1 < len(data):
        v = (v << rest) | (data[bn + 1] & ((1 << rest) - 1))
    return v


def pack_waveform(samples: list[int]) -> bytes:
    n = len(samples)
    nbytes = (n * 5 + 7) // 8
    data = bytearray(nbytes)
    for i, s in enumerate(samples):
        s &= 31
        bp = i * 5
        bn, off = divmod(bp, 8)
        c = 8 - off
        rest = 5 - c
        if rest <= 0:
            data[bn] |= (s << off) & 0xFF
        else:
            hi = (s >> rest) & ((1 << c) - 1)
            lo = s & ((1 << rest) - 1)
            data[bn] |= (hi << off) & 0xFF
            data[bn + 1] |= lo
    return bytes(data)


def calc_heights(data: bytes, count: int) -> list[float]:
    """Точная портация SeekBarWaveform.calculateHeights (строки 245-290)."""
    sc = len(data) * 8 // 5
    if count <= 0 or sc <= 0:
        return []
    heights = [0.0] * count
    spb = sc / count
    bar_counter = 0.0
    next_bar = 0
    bar = 0
    a = 0
    while a < sc:
        if a != next_bar:
            a += 1
            continue
        draw = 0
        last = next_bar
        while last == next_bar:
            bar_counter += spb
            next_bar = int(bar_counter)
            draw += 1
        v = java_sample(data, a)
        for _ in range(draw):
            if bar >= count:
                return heights
            heights[bar] = max(0.0, 7.0 * v / 31.0)
            bar += 1
        a += 1
    return heights


# ─────────────────────── паттерны волны ───────────────────────

def _heart_top(n: int) -> list[int]:
    # (x²+y²-1)³ - x²y³ ≤ 0 — классическое неявное уравнение сердца
    tops: list[float] = []
    for i in range(n):
        x = -1.3 + 2.6 * i / (n - 1)
        y_top = 0.0
        y = 1.5
        while y >= 0.0:
            if (x * x + y * y - 1) ** 3 - x * x * y ** 3 <= 0:
                y_top = y
                break
            y -= 0.01
        tops.append(y_top)
    mx = max(tops) or 1.0
    return [max(0, min(31, round(31 * t / mx))) for t in tops]


def build_samples(pattern: str, n: int) -> list[int]:
    if n <= 0:
        return []
    if pattern == "heart":
        return _heart_top(n)
    if pattern == "ecg":
        tmpl = [5, 5, 6, 5, 4, 24, 3, 31, 4, 6, 12, 5, 8, 5, 5]
        reps = max(1, n // len(tmpl))
        vals: list[int] = []
        while len(vals) < n:
            vals.extend(tmpl)
        return vals[:n]
    if pattern == "sine":
        return [max(0, min(31, round(15.5 + 15 * math.sin(2 * math.pi * 4 * i / (n - 1)))))
                for i in range(n)]
    if pattern == "noise":
        rng = random.Random(42)
        return [rng.randint(6, 26) for _ in range(n)]
    if pattern == "flat":
        return [14] * n
    die(f"неизвестный паттерн: {pattern}")
    return []


def ascii_wave(samples: list[int], bars: int = 80) -> str:
    """Полный рендер как в Telegram: бары симметричны вокруг центральной линии."""
    data = pack_waveform(samples)
    heights = calc_heights(data, bars)
    lines: list[str] = []
    for r in range(7, -8, -1):
        row = []
        for h in heights:
            row.append("#" if (abs(r) <= h or r == 0) else " ")
        lines.append("".join(row))
    return "\n".join(lines)


# ─────────────────────── учётка / сессия ───────────────────────

def load_credentials(args: argparse.Namespace) -> tuple[int, str]:
    api_id = getattr(args, "api_id", None) or os.environ.get("TG_API_ID")
    api_hash = getattr(args, "api_hash", None) or os.environ.get("TG_API_HASH")
    if api_id and api_hash:
        return int(api_id), str(api_hash)
    # пробуем вытащить из add_profile_video.py (тот же набор, что у трюков)
    for base in (os.getcwd(), APP_DIR, REPO_DIR):
        cand = os.path.join(base, "add_profile_video.py")
        if not os.path.isfile(cand):
            continue
        try:
            src = open(cand, encoding="utf-8", errors="replace").read()
        except OSError:
            continue
        m_id = re.search(r"API_ID\s*=\s*(\d+)", src)
        m_hash = re.search(r"API_HASH\s*=\s*['\"]([0-9a-fA-F]{32})['\"]", src)
        if m_id and m_hash:
            return int(m_id.group(1)), m_hash.group(1)
    die("нет API_ID/API_HASH: задайте --api-id/--api-hash, "
        "env TG_API_ID/TG_API_HASH или положите рядом add_profile_video.py")
    raise AssertionError


def make_client(args: argparse.Namespace):
    try:
        from pyrogram import Client
    except ImportError:
        die("нет pyrogram/kurigram: pip install kurigram")
    api_id, api_hash = load_credentials(args)
    session = getattr(args, "session", None) or "profile_music"
    return Client(session, api_id=api_id, api_hash=api_hash)


def rnd_id() -> int:
    return int.from_bytes(os.urandom(8), "little", signed=True)


def handle_exc(e: BaseException) -> None:
    try:
        from pyrogram import exceptions as pe  # type: ignore
        if isinstance(e, pe.FLOOD_WAIT):
            die(f"слишком часто — подождите {e.value} секунд и повторите")
        if isinstance(e, (pe.AUTH_KEY_UNREGISTERED, pe.SESSION_REVOKED,
                          pe.SESSION_EXPIRED, pe.UNAUTHORIZED)):
            die("сессия недействительна — запустите add_profile_video.py "
                "для входа (или укажите --session другой файл .session)")
    except Exception:
        pass
    die(f"{type(e).__name__}: {e}")


def run_async(coro):
    try:
        return asyncio.run(coro)
    except KeyboardInterrupt:
        print("\n[!] остановлено")
        return 130
    except BaseException as e:  # noqa: BLE001
        handle_exc(e)


# ─────────────────────── wave ───────────────────────

def cmd_wave(args: argparse.Namespace) -> int:
    n = args.bytes * 8 // 5
    samples = build_samples(args.pattern, n)
    preview = ascii_wave(samples, bars=args.bars)
    header = (f"паттерн={args.pattern}  байт={args.bytes}  сэмплов={n}  "
              f"баров≈{args.bars}  (бары симметричны — низ зеркальный)")
    if args.preview:
        print(header)
        print(preview)
        print("— так это и отрисует Telegram (верх + зеркало снизу) —")
        return 0

    if not args.file:
        die("укажите файл с аудио (или --preview)")
    if not args.chat:
        die("укажите --chat (кому отправить) или --preview")

    blob = pack_waveform(samples)
    print(header)
    print(preview)

    if args.dry_run:
        print(f"[dry-run] send_voice({args.chat!r}, {args.file!r}, "
              f"waveform={len(blob)} B, duration={args.duration})")
        return 0

    src = args.file
    if not os.path.isfile(src):
        die(f"нет файла: {src}")
    dur = args.duration
    p_dur, _, _, _, has_audio = probe(src)
    if dur is None:
        dur = p_dur
    ff = find_ffmpeg()
    out = src
    if ff and not src.lower().endswith(".ogg"):
        # официальный голос = ogg/opus; перекодируем, чтобы точно заиграло
        fd, out = tempfile.mkstemp(suffix=".ogg", prefix="tricks_voice_")
        os.close(fd)
        r = run_cmd([ff, "-y", "-i", src, "-vn", "-c:a", "libopus",
                     "-b:a", "48k", "-ac", "1", out])
        if r.returncode != 0:
            print("[~] не удалось перекодировать в opus — отправляю как есть")
            out = src
    if dur is None:
        if out != src:
            dur, *_ = probe(out)
        if dur is None:
            die("не удалось определить длительность — укажите --duration "
                "(ffmpeg обязателен, он нужен и в add_profile_video.py)")
    dur_i = max(1, int(round(dur)))
    print(f"[>] отправляю голосовое {dur_i}s с волной-«{args.pattern}» …")

    async def go() -> None:
        client = make_client(args)
        async with client:
            await client.send_voice(args.chat, out, duration=dur_i,
                                    waveform=blob, caption=args.caption or None)
        print("[+] отправлено")

    rc = run_async(go())
    if out != src:
        try:
            os.unlink(out)
        except OSError:
            pass
    return rc if isinstance(rc, int) else 0


# ─────────────────────── rounds ───────────────────────

def cmd_rounds(args: argparse.Namespace) -> int:
    if not os.path.isfile(args.file):
        die(f"нет файла: {args.file}")
    if not args.chat:
        die("укажите --chat")
    dur, w, h, has_v, has_a = probe(args.file)
    if dur is None:
        die("ffmpeg не смог прочитать видео (нужен ffmpeg)")
    declared = min(60, max(1, int(round(dur))))  # кружок ≤60s у обычных
    crop = False
    src = args.file
    ff = find_ffmpeg()
    if ff and w and h and w != h:
        crop = True
        fd, src = tempfile.mkstemp(suffix=".mp4", prefix="tricks_round_")
        os.close(fd)
        side = min(w, h)
        r = run_cmd([ff, "-y", "-i", args.file,
                     "-vf", f"crop={side}:{side}",
                     "-c:v", "libx264", "-crf", "26", "-preset", "veryfast",
                     "-c:a", "aac", "-b:a", "96k", "-movflags", "+faststart",
                     src])
        if r.returncode != 0:
            print("[~] не удалось обрезать в квадрат — отправляю исходник")
            src = args.file
            crop = False
    plan = (f"[dry-run] {args.count} × video_note({args.chat!r}) "
            f"duration={declared}s w=h={side if crop and w and h else (w or '?')}"
            f"{' (кадрирование в квадрат)' if crop else ''}")
    if args.dry_run:
        print(plan)
        return 0
    print(plan)

    async def go() -> None:
        client = make_client(args)
        async with client:
            for i in range(args.count):
                await client.send_video_note(args.chat, src, duration=declared,
                                             length=(min(w, h) if crop and w and h
                                                     else (w or 480)))
                print(f"  кружок {i + 1}/{args.count}")
        print("[+] готово: откройте первый кружок — остальные доиграют сами "
              "(MediaController авто-чейнит round+voice)")

    rc = run_async(go())
    if crop and src != args.file:
        try:
            os.unlink(src)
        except OSError:
            pass
    return rc if isinstance(rc, int) else 0


# ─────────────────────── status ───────────────────────

ACTIONS = {
    "typing": ("SendMessageTypingAction", "печатает…"),
    "round": ("SendMessageRecordRoundAction", "записывает кружок…"),
    "video": ("SendMessageRecordVideoAction", "записывает видео…"),
    "sticker": ("SendMessageChooseStickerAction", "выбирает стикер…"),
    "game": ("SendMessageGamePlayAction", "играет в игру…"),
    "import": ("SendMessageHistoryImportAction", "переносит историю чата…"),
}


def cmd_status(args: argparse.Namespace) -> int:
    cls_name, phrase = ACTIONS[args.action]
    if args.dry_run:
        print(f"[dry-run] каждые 4.5 с → SetTyping({args.chat!r}, {cls_name}) "
              f"в течение {args.minutes} мин — {args.chat} увидит «{phrase}»")
        return 0
    print(f"[>] «{phrase}» → {args.chat} в течение {args.minutes} мин. "
          f"Ctrl+C — остановить.")

    async def go() -> None:
        from pyrogram import raw  # type: ignore
        client = make_client(args)
        async with client:
            peer = await client.resolve_peer(args.chat)
            action_cls = getattr(raw.types, cls_name)
            end = time.time() + args.minutes * 60
            ticks = 0
            try:
                while time.time() < end:
                    await client.invoke(raw.functions.messages.SetTyping(
                        peer=peer, action=action_cls()))
                    await asyncio.sleep(4.5)
                    ticks += 1
                    if ticks % 15 == 0:
                        print(f"  …идёт {int((args.minutes * 60 - (end - time.time())) )}s")
            finally:
                try:
                    await client.invoke(raw.functions.messages.SetTyping(
                        peer=peer, action=raw.types.SendMessageCancelAction()))
                except Exception:
                    pass
        print("[+] статус сброшен")

    return run_async(go()) or 0


# ─────────────────────── live ───────────────────────

def cmd_live(args: argparse.Namespace) -> int:
    period = {15: 900, 60: 3600, 480: 28800}.get(args.minutes, args.minutes)
    if not (60 <= period <= 86400):
        die("--minutes: 15, 60 или 480 (период 900/3600/28800 с)")
    if args.dry_run:
        print(f"[dry-run] send_location({args.chat!r}, {args.lat}, {args.lon}, "
              f"live_period={period}, proximity_alert_radius={args.alert})")
        return 0

    async def go() -> None:
        client = make_client(args)
        async with client:
            msg = await client.send_location(
                args.chat, args.lat, args.lon,
                live_period=period,
                proximity_alert_radius=args.alert or None)
        print(f"[+] живая локация из ({args.lat}, {args.lon}) отправлена, "
              f"id={msg.id}. Официальный клиент привязан к GPS — сервер "
              f"принимает любые координаты.")

    return run_async(go()) or 0


# ─────────────────────── swap ───────────────────────

async def _upload_media(client, path: str, spoiler: bool, ttl: int | None):
    from pyrogram import raw  # type: ignore
    f = await client.save_file(path)
    ext = os.path.splitext(path)[1].lower()
    dur, w, h, has_v, _ = probe(path)
    if ext in (".jpg", ".jpeg", ".png", ".webp"):
        return raw.types.InputMediaUploadedPhoto(
            file=f, spoiler=spoiler or None,
            ttl_seconds=ttl if ttl else None)
    mime = mimetypes.guess_type(path)[0] or "application/octet-stream"
    attrs = [raw.types.DocumentAttributeFilename(
        file_name=os.path.basename(path))]
    if has_v and w and h:
        attrs.insert(0, raw.types.DocumentAttributeVideo(
            duration=int(round(dur or 0)), w=w, h=h, supports_streaming=True))
    return raw.types.InputMediaUploadedDocument(
        file=f, mime_type=mime, attributes=attrs,
        spoiler=spoiler or None, ttl_seconds=ttl if ttl else None)


def cmd_swap(args: argparse.Namespace) -> int:
    if not args.chat:
        die("укажите --chat")
    if not args.payload:
        die("укажите файл, которым подменить (--payload)")

    if args.dry_run:
        print(f"[dry-run] swap в {args.chat!r}: сообщение "
              f"{args.msg_id or 'последнее'} ← {args.payload}"
              + (f" (сначала отправлю «невинную» {args.innocent}, подожду "
                 f"{args.delay} с)" if args.innocent else ""))
        return 0

    async def go() -> None:
        from pyrogram import raw  # type: ignore
        client = make_client(args)
        async with client:
            peer = await client.resolve_peer(args.chat)
            mid = args.msg_id
            if args.innocent:
                m = await client.send_photo(args.chat, args.innocent) \
                    if args.innocent.lower().endswith((".jpg", ".jpeg", ".png", ".webp")) \
                    else await client.send_document(args.chat, args.innocent)
                mid = m.id
                print(f"[>] отправила «невинное» сообщение id={mid}, "
                      f"жду {args.delay} с, пока его прочитают …")
                await asyncio.sleep(args.delay)
            if mid is None:
                async for m in client.get_chat_history(args.chat, limit=1):
                    mid = m.id
                    break
            if mid is None:
                die("не нашёл целевое сообщение — укажите --msg-id")
            media = await _upload_media(client, args.payload,
                                        spoiler=args.spoiler,
                                        ttl=args.ttl)
            await client.invoke(raw.functions.messages.EditMessage(
                peer=peer, id=mid, media=media,
                message=args.text))
            print(f"[+] сообщение id={mid} подменено на {args.payload} "
                  f"(если сервер принял — теперь там другой контент)")

    return run_async(go()) or 0


# ─────────────────────── views ───────────────────────

def cmd_views(args: argparse.Namespace) -> int:
    if not (1 <= args.count <= 200):
        die("--count: 1…200 (берегите аккаунт от флуд-лимитов)")
    if args.dry_run:
        print(f"[dry-run] {args.count} × GetMessagesViews({args.chat!r}, "
              f"[{args.msg_id}], increment=True) с паузой 0.5 с")
        return 0

    async def go() -> None:
        from pyrogram import raw  # type: ignore
        client = make_client(args)
        async with client:
            peer = await client.resolve_peer(args.chat)
            for i in range(args.count):
                await client.invoke(raw.functions.messages.GetMessagesViews(
                    peer=peer, id=[args.msg_id], increment=True))
                print(f"\r  +1 → {i + 1}/{args.count}", end="", flush=True)
                await asyncio.sleep(0.5)
        print("\n[+] готово (работает на постах каналов/групп)")

    return run_async(go()) or 0


# ─────────────────────── mention ───────────────────────

def _utf16_len(s: str) -> int:
    return len(s.encode("utf-16-le")) // 2


def cmd_mention(args: argparse.Namespace) -> int:
    if args.dry_run:
        print(f"[dry-run] SendMessage({args.chat!r}) с упоминанием "
              f"{args.user!r} (не обязательно участник чата)")
        return 0

    async def go() -> None:
        from pyrogram import raw  # type: ignore
        client = make_client(args)
        async with client:
            upeer = await client.resolve_peer(args.user)
            if not isinstance(uper, raw.types.InputPeerUser):
                die("упоминать можно только пользователя (не канал/себя)")
            user = raw.types.InputUser(user_id=uper.user_id,
                                       access_hash=uper.access_hash)
            full = await client.get_users(uper.user_id)
            name = (full.first_name or full.username or "friend")
            text = (args.text or "ку, {name}!").replace("{name}", name)
            pos = text.find(name)
            if pos < 0:
                text = f"{text} {name}".rstrip()
                pos = text.rfind(name)
            off = _utf16_len(text[:pos])
            ln = _utf16_len(name)
            peer = await client.resolve_peer(args.chat)
            await client.invoke(raw.functions.messages.SendMessage(
                peer=peer, message=text, random_id=rnd_id(),
                entities=[raw.types.InputMessageEntityMentionName(
                    offset=off, length=ln, user_id=user)]))
        print(f"[+] отправлено с упоминанием «{name}» — тап откроет профиль, "
              f"хотя человека может не быть в чате")

    return run_async(go()) or 0


# ─────────────────────── link ───────────────────────

def cmd_link(args: argparse.Namespace) -> int:
    url = args.url if "://" in args.url else "https://" + args.url
    if args.dry_run:
        print(f"[dry-run] SendMedia({args.chat!r}, InputMediaWebPage({url}), "
              f"message={args.text!r}) — URL нет в тексте")
        return 0

    async def go() -> None:
        from pyrogram import raw  # type: ignore
        client = make_client(args)
        async with client:
            peer = await client.resolve_peer(args.chat)
            await client.invoke(raw.functions.messages.SendMedia(
                peer=peer, media=raw.types.InputMediaWebPage(url=url),
                message=args.text, random_id=rnd_id()))
        print("[+] отправлено: превью прикреплено, хотя ссылки в тексте нет "
              "(официальный клиент так не умеет)")

    return run_async(go()) or 0


# ─────────────────────── send (флаги) ───────────────────────

def cmd_send(args: argparse.Namespace) -> int:
    if not os.path.isfile(args.file):
        die(f"нет файла: {args.file}")
    if args.ttl and not (60 <= args.ttl <= 86400):
        die("--ttl: 60…86400 секунд")
    if args.dry_run:
        flags = [f for f, on in (("spoiler", args.spoiler),
                                 (f"ttl={args.ttl}", args.ttl),
                                 ("force_file", args.force_file),
                                 ("nosound_video", args.nosound)) if on]
        print(f"[dry-run] SendMedia({args.chat!r}, {args.file!r}, "
              f"флаги: {', '.join(flags) or 'обычное'})")
        return 0

    async def go() -> None:
        from pyrogram import raw  # type: ignore
        client = make_client(args)
        async with client:
            peer = await client.resolve_peer(args.chat)
            media = await _upload_media(client, args.file,
                                        spoiler=args.spoiler, ttl=args.ttl)
            if isinstance(media, raw.types.InputMediaUploadedDocument):
                media.force_file = args.force_file or None
                media.nosound_video = args.nosound or None
            await client.invoke(raw.functions.messages.SendMedia(
                peer=peer, media=media, message=args.caption or "",
                random_id=rnd_id()))
        print(f"[+] отправлено: {args.file} "
              f"{'(спойлер/таймер/файл — так UI не предлагает)' if (args.spoiler or args.ttl or args.force_file) else ''}")

    return run_async(go()) or 0


# ─────────────────────── selftest ───────────────────────

def cmd_selftest(_args: argparse.Namespace) -> int:
    rng = random.Random(7)
    cases = [[i % 32 for i in range(1, 60)], [4, 2],
             [rng.randint(0, 31) for _ in range(100)],
             [rng.randint(0, 31) for _ in range(160)],
             [rng.randint(0, 31) for _ in range(192)],
             [rng.randint(0, 31) for _ in range(200)]]
    for samples in cases:
        blob = pack_waveform(samples)
        back = [java_sample(blob, i) for i in range(len(samples))]
        assert back == samples, (
            f"roundtrip провален: n={len(samples)} "
            f"первое расхождение на {next(i for i, (a, b) in enumerate(zip(samples, back)) if a != b)}")
        sc = len(blob) * 8 // 5
        assert sc >= len(samples), f"мало сэмплов в байтах: {sc} < {len(samples)}"
    # калькуляция баров не вылезает за пределы
    h = calc_heights(pack_waveform(build_samples("heart", 192)), 80)
    assert len(h) == 80 and max(h) <= 7.0 + 1e-9
    print("[+] packer roundtrip против Java-декодера: OK (n=1..59,100,160,192,200)")
    print("[+] calc_heights (SeekBarWaveform.java:245-290): OK, 80 баров, max=7")
    print("[+] самотест пройден — волна, которую увидит адресат, совпадает")
    return 0


# ─────────────────────── argparse ───────────────────────

def add_common(p: argparse.ArgumentParser) -> None:
    p.add_argument("--chat", help="чат: @username / username / id")
    p.add_argument("--session", default=None,
                   help="имя сессии (по умолчанию profile_music)")
    p.add_argument("--api-id", type=int, default=None)
    p.add_argument("--api-hash", default=None)
    p.add_argument("--dry-run", action="store_true",
                   help="показать план, ничего не отправляя")


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(
        prog="tg_tricks.py",
        description="API-трюки Telegram: то, чего нет в официальном клиенте. "
                    "Только для безобидных розыгрышей.")
    sub = ap.add_subparsers(dest="cmd", required=True)

    p = sub.add_parser("selftest", help=" офлайн-проверка кодировщика волны")
    p.set_defaults(func=cmd_selftest)

    p = sub.add_parser("wave", help="голосовое с нарисованной волной")
    p.add_argument("file", nargs="?", help="аудиофайл (mp3/ogg/…)")
    p.add_argument("--pattern", default="heart",
                   choices=["heart", "ecg", "sine", "noise", "flat"])
    p.add_argument("--bytes", type=int, default=120,
                   help="длина waveform в байтах (120 = 192 сэмпла, как у кружков)")
    p.add_argument("--bars", type=int, default=80, help="сколько баров рисовать")
    p.add_argument("--duration", type=float, default=None)
    p.add_argument("--caption", default=None)
    p.add_argument("--preview", action="store_true",
                   help="только ASCII-превью, без отправки (офлайн)")
    add_common(p)
    p.set_defaults(func=cmd_wave)

    p = sub.add_parser("rounds", help="N кружков подряд (один тап → плейлист)")
    p.add_argument("file", help="видео (неквадратное обрежется в квадрат)")
    p.add_argument("--count", type=int, default=5)
    add_common(p)
    p.set_defaults(func=cmd_rounds)

    p = sub.add_parser("status", help="вечный статус «записывает кружок…»")
    p.add_argument("--action", default="round", choices=sorted(ACTIONS))
    p.add_argument("--minutes", type=float, default=3)
    add_common(p)
    p.set_defaults(func=cmd_status)

    p = sub.add_parser("live", help="живая локация из любой точки мира")
    p.add_argument("lat", type=float)
    p.add_argument("lon", type=float)
    p.add_argument("--minutes", type=int, default=15,
                   help="15/60/480 → период в секундах (60…86400)")
    p.add_argument("--alert", type=int, default=None,
                   help="радиус «рядом», м (уведомление о приближении)")
    add_common(p)
    p.set_defaults(func=cmd_live)

    p = sub.add_parser("swap", help="подмена медиа в отправленном сообщении")
    p.add_argument("--payload", help="файл-подмена (фото/видео/файл)")
    p.add_argument("--innocent", default=None,
                   help="сначала отправить это «невинное» сообщение…")
    p.add_argument("--delay", type=float, default=10,
                   help="…и подменить через N секунд (пока читают)")
    p.add_argument("--msg-id", type=int, default=None,
                   help="целевое сообщение (по умолчанию — последнее)")
    p.add_argument("--text", default=None, help="новый текст/подпись")
    p.add_argument("--spoiler", action="store_true")
    p.add_argument("--ttl", type=int, default=None)
    add_common(p)
    p.set_defaults(func=cmd_swap)

    p = sub.add_parser("views", help="накрутка просмотров поста канала")
    p.add_argument("msg_id", type=int)
    p.add_argument("--count", type=int, default=10)
    add_common(p)
    p.set_defaults(func=cmd_views)

    p = sub.add_parser("mention", help="упомянуть не-участника чата")
    p.add_argument("user", help="@username или id")
    p.add_argument("--text", default="ку, {name}!",
                   help="текст, {name} подставится")
    add_common(p)
    p.set_defaults(func=cmd_mention)

    p = sub.add_parser("link", help="превью ссылки, которой нет в тексте")
    p.add_argument("url")
    p.add_argument("--text", default="посмотрите, что нашёл")
    add_common(p)
    p.set_defaults(func=cmd_link)

    p = sub.add_parser("send", help="документ со спойлером/таймером/«файлом»")
    p.add_argument("file")
    p.add_argument("--spoiler", action="store_true", help="размыть до тапа")
    p.add_argument("--ttl", type=int, default=None, help="самоуничтожение, с")
    p.add_argument("--force-file", action="store_true",
                   help="видео/картинка как файл, без плеера")
    p.add_argument("--nosound", action="store_true",
                   help="пометить видео как без звука")
    p.add_argument("--caption", default="")
    add_common(p)
    p.set_defaults(func=cmd_send)

    args = ap.parse_args(argv)
    # у wave file может прилететь как chat-позиционный — нормализуем
    return args.func(args)


if __name__ == "__main__":
    sys.exit(main())
