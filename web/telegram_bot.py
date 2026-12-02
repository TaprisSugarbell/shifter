import calendar
import io
import json
import logging
import os
import threading
import time
from datetime import datetime, timedelta

from PIL import Image
from telegram import InlineKeyboardButton, InlineKeyboardMarkup, Update
from telegram.error import Conflict
from telegram.ext import (
    Application,
    CallbackQueryHandler,
    CommandHandler,
    ContextTypes,
    MessageHandler,
    filters,
)

from database import get_db
from renderer import MONTHS, display_name
from web_export import render_png

log = logging.getLogger("shifter_bot")
if not log.handlers:
    _h = logging.StreamHandler()
    _h.setFormatter(logging.Formatter("[telegram] %(levelname)s %(name)s: %(message)s"))
    log.addHandler(_h)
    log.setLevel(logging.INFO)

HELP_TEXT = (
    "Comandos (español / english):\n"
    "/hoy · /today · /now (nw) — quién va hoy\n"
    "/manana · /tomorrow (tmrrw) — quién va mañana\n"
    "/semana · /week · /weekend (wknd) [next|prev] — semana actual o siguiente/anterior\n"
    "/mes · /month [mes] [año] — mes (ej. /mes 8 2026)\n"
    "/estadisticas · /stats · /statistics [mes] [año] — estadísticas del mes\n"
    "/yo · /me — elegir quién eres\n"
    "/comparar · /compare — personas para buscar coincidencias\n"
    "/cancel — quitar la comparación\n"
    "/calidad · /quality — enviar foto o archivo (PNG)"
)


class ChatState:
    def __init__(self):
        self.person_id = None
        self.compare = set()
        self.mode = "libres"
        self.send = "photo"

    def to_json(self):
        return {
            "person_id": self.person_id,
            "compare": sorted(self.compare),
            "mode": self.mode,
            "send": self.send,
        }

    @staticmethod
    def from_json(data):
        st = ChatState()
        if isinstance(data, dict):
            st.person_id = data.get("person_id")
            st.compare = {int(x) for x in (data.get("compare") or [])}
            st.mode = data.get("mode") or "libres"
            st.send = data.get("send") or "photo"
        return st


class BotRuntime:
    def __init__(self, token):
        self.token = token
        self.states = {}
        self.lock = threading.Lock()
        self.state_file = os.path.join(os.path.dirname(os.path.abspath(__file__)),
                                       "data", "bot_state.json")
        self._load_state()
        self.app = Application.builder().token(token).build()
        self._register()

    def _load_state(self):
        try:
            if os.path.exists(self.state_file):
                with open(self.state_file, "r", encoding="utf-8") as f:
                    raw = json.load(f)
                for uid, data in raw.items():
                    self.states[str(uid)] = ChatState.from_json(data)
        except Exception:
            log.exception("No se pudo cargar el estado del bot")

    def save_state(self):
        try:
            os.makedirs(os.path.dirname(self.state_file), exist_ok=True)
            with open(self.state_file, "w", encoding="utf-8") as f:
                json.dump({uid: st.to_json() for uid, st in self.states.items()},
                          f, ensure_ascii=False, indent=2)
        except Exception:
            log.exception("No se pudo guardar el estado del bot")

    def state_of(self, uid):
        uid = str(uid)
        with self.lock:
            if uid not in self.states:
                self.states[uid] = ChatState()
            return self.states[uid]

    def uid_of(self, update):
        user = update.effective_user
        return str(user.id) if user else str(update.effective_chat.id)

    def _register(self):
        commands = {
            "start": "cmd_start",
            "hoy": "cmd_hoy", "today": "cmd_hoy", "now": "cmd_hoy", "nw": "cmd_hoy",
            "manana": "cmd_manana", "tomorrow": "cmd_manana", "tmrrw": "cmd_manana", "tmrw": "cmd_manana",
            "semana": "cmd_semana", "week": "cmd_semana", "weekend": "cmd_semana", "wknd": "cmd_semana",
            "mes": "cmd_mes", "month": "cmd_mes",
            "estadisticas": "cmd_estadisticas", "stats": "cmd_estadisticas", "statistics": "cmd_estadisticas",
            "yo": "cmd_yo", "me": "cmd_yo", "whoami": "cmd_yo",
            "comparar": "cmd_comparar", "compare": "cmd_comparar",
            "cancel": "cmd_cancel",
            "calidad": "cmd_calidad", "quality": "cmd_calidad",
            "ayuda": "cmd_ayuda", "help": "cmd_help",
        }
        for name, method in commands.items():
            self.app.add_handler(CommandHandler(name, getattr(self, method)))
        self.app.add_handler(MessageHandler(
            filters.TEXT & filters.Regex(r"^/mañana(?:\s|$)"), self.cmd_manana))
        self.app.add_handler(CallbackQueryHandler(self.on_callback))

    def people_keyboard(self, st, prefix="p"):
        conn = get_db()
        try:
            people = [dict(r) for r in conn.execute(
                "SELECT * FROM people ORDER BY is_primary DESC, name")]
        finally:
            conn.close()
        rows = []
        for p in people:
            mark = "✅ " if st.person_id == p["id"] else ""
            rows.append([InlineKeyboardButton(
                f"{mark}{display_name(p)}", callback_data=f"{prefix}:{p['id']}")])
        return InlineKeyboardMarkup(rows)

    def compare_keyboard(self, st):
        conn = get_db()
        try:
            people = [dict(r) for r in conn.execute(
                "SELECT * FROM people ORDER BY is_primary DESC, name")]
        finally:
            conn.close()
        rows = []
        for p in people:
            if p["id"] == st.person_id:
                continue
            mark = "✅ " if p["id"] in st.compare else ""
            rows.append([InlineKeyboardButton(
                f"{mark}{display_name(p)}", callback_data=f"cmp:{p['id']}")])
        rows.append([
            InlineKeyboardButton("📅 Libres", callback_data="mode:libres"),
            InlineKeyboardButton("🔄 Turnos", callback_data="mode:turnos"),
            InlineKeyboardButton("❌ Quitar", callback_data="mode:off"),
        ])
        return InlineKeyboardMarkup(rows)

    def quality_keyboard(self, st):
        return InlineKeyboardMarkup([
            [
                InlineKeyboardButton(
                    "📷 Foto (JPG)" + (" ✅" if st.send == "photo" else ""),
                    callback_data="send:photo"),
                InlineKeyboardButton(
                    "📄 Archivo (PNG)" + (" ✅" if st.send == "file" else ""),
                    callback_data="send:file"),
            ]
        ])

    async def send_image(self, update, img_bytes, filename):
        st = self.state_of(self.uid_of(update))
        if st.send == "file":
            await update.effective_message.reply_document(
                document=img_bytes, filename=filename)
        else:
            jpg = io.BytesIO()
            Image.open(io.BytesIO(img_bytes)).convert("RGB").save(jpg, format="JPEG", quality=90)
            await update.effective_message.reply_photo(
                photo=jpg.getvalue(), filename=filename.replace(".png", ".jpg"))

    async def cmd_start(self, update: Update, context: ContextTypes.DEFAULT_TYPE):
        st = self.state_of(self.uid_of(update))
        await update.effective_message.reply_text(
            "Hola 👋 Soy el bot del calendario (solo consultas).\n\n"
            "Primero elige quién eres:",
            reply_markup=self.people_keyboard(st))

    async def cmd_help(self, update: Update, context: ContextTypes.DEFAULT_TYPE):
        await update.effective_message.reply_text(HELP_TEXT)
    cmd_ayuda = cmd_help

    async def cmd_yo(self, update: Update, context: ContextTypes.DEFAULT_TYPE):
        st = self.state_of(self.uid_of(update))
        await update.effective_message.reply_text(
            "Elige quién eres:", reply_markup=self.people_keyboard(st))

    async def cmd_hoy(self, update: Update, context: ContextTypes.DEFAULT_TYPE):
        st = self.state_of(self.uid_of(update))
        if st.person_id is None:
            await update.effective_message.reply_text(
                "Primero elige quién eres con /yo", reply_markup=self.people_keyboard(st))
            return
        now = datetime.now()
        png = render_png("day", now.year, now.month, st.person_id, list(st.compare), st.mode,
                         anchor=now.strftime("%Y-%m-%d"))
        await self.send_image(update, png, f"hoy_{now:%Y-%m-%d}.png")

    async def cmd_manana(self, update: Update, context: ContextTypes.DEFAULT_TYPE):
        st = self.state_of(self.uid_of(update))
        if st.person_id is None:
            await update.effective_message.reply_text(
                "Primero elige quién eres con /yo", reply_markup=self.people_keyboard(st))
            return
        d = datetime.now() + timedelta(days=1)
        png = render_png("day", d.year, d.month, st.person_id, list(st.compare), st.mode,
                         anchor=d.strftime("%Y-%m-%d"))
        await self.send_image(update, png, f"manana_{d:%Y-%m-%d}.png")

    async def cmd_semana(self, update: Update, context: ContextTypes.DEFAULT_TYPE):
        st = self.state_of(self.uid_of(update))
        if st.person_id is None:
            await update.effective_message.reply_text(
                "Primero elige quién eres con /yo", reply_markup=self.people_keyboard(st))
            return
        now = datetime.now()
        anchor = now
        if context.args:
            arg = str(context.args[0] or "").strip().lower()
            if arg in ("next", "siguiente", "proxima", "próxima"):
                anchor = now + timedelta(days=7)
            elif arg in ("prev", "anterior"):
                anchor = now - timedelta(days=7)
        png = render_png("week", anchor.year, anchor.month, st.person_id,
                         list(st.compare), st.mode, anchor=anchor.strftime("%Y-%m-%d"))
        await self.send_image(update, png, f"semana_{anchor:%Y-%m-%d}.png")

    async def cmd_mes(self, update: Update, context: ContextTypes.DEFAULT_TYPE):
        st = self.state_of(self.uid_of(update))
        if st.person_id is None:
            await update.effective_message.reply_text(
                "Primero elige quién eres con /yo", reply_markup=self.people_keyboard(st))
            return
        year, month, err = self._parse_month(context.args)
        if err:
            await update.effective_message.reply_text(err)
            return
        png = render_png("mes", year, month, st.person_id, list(st.compare), st.mode)
        await self.send_image(update, png, f"calendario_{year:04d}-{month:02d}.png")

    async def cmd_estadisticas(self, update: Update, context: ContextTypes.DEFAULT_TYPE):
        st = self.state_of(self.uid_of(update))
        if st.person_id is None:
            await update.effective_message.reply_text(
                "Primero elige quién eres con /yo", reply_markup=self.people_keyboard(st))
            return
        year, month, err = self._parse_month(context.args)
        if err:
            await update.effective_message.reply_text(err)
            return
        png = render_png("stats", year, month, st.person_id)
        await self.send_image(update, png, f"stats_{year:04d}-{month:02d}.png")
    cmd_stats = cmd_estadisticas

    def _parse_month(self, args):
        now = datetime.now()
        month = now.month
        year = now.year
        if args:
            try:
                month = int(args[0])
                if len(args) > 1:
                    year = int(args[1])
            except ValueError:
                return year, month, "Uso: /mes [mes] [año] — ej. /mes 8 2026"
            if not 1 <= month <= 12:
                return year, month, "El mes debe estar entre 1 y 12."
        return year, month, None

    async def cmd_comparar(self, update: Update, context: ContextTypes.DEFAULT_TYPE):
        st = self.state_of(self.uid_of(update))
        if st.person_id is None:
            await update.effective_message.reply_text(
                "Primero elige quién eres con /yo", reply_markup=self.people_keyboard(st))
            return
        await update.effective_message.reply_text(
            "Personas con las que buscar coincidencias (toca para activar/quitar):",
            reply_markup=self.compare_keyboard(st))

    async def cmd_cancel(self, update: Update, context: ContextTypes.DEFAULT_TYPE):
        st = self.state_of(self.uid_of(update))
        st.compare = set()
        self.save_state()
        await update.effective_message.reply_text("Comparación quitada ✅")

    async def cmd_calidad(self, update: Update, context: ContextTypes.DEFAULT_TYPE):
        st = self.state_of(self.uid_of(update))
        await update.effective_message.reply_text(
            "¿Cómo envío las imágenes?", reply_markup=self.quality_keyboard(st))

    async def on_callback(self, update: Update, context: ContextTypes.DEFAULT_TYPE):
        q = update.callback_query
        data = q.data or ""
        st = self.state_of(str(q.from_user.id))
        await q.answer()
        if data.startswith("p:"):
            st.person_id = int(data.split(":", 1)[1])
            self.save_state()
            await q.edit_message_text("Listo ✅\n" + HELP_TEXT,
                                      reply_markup=self.people_keyboard(st))
            return
        if data.startswith("cmp:"):
            pid = int(data.split(":", 1)[1])
            if pid in st.compare:
                st.compare.discard(pid)
            else:
                st.compare.add(pid)
            self.save_state()
            await q.edit_message_text("Coincidencias: toca para activar/quitar.",
                                      reply_markup=self.compare_keyboard(st))
            return
        if data.startswith("mode:"):
            mode = data.split(":", 1)[1]
            if mode == "off":
                st.compare = set()
                self.save_state()
                await q.edit_message_text("Comparaciones quitadas ✅")
                return
            st.mode = mode
            self.save_state()
            await q.edit_message_text(
                "Modo de comparación: " + ("📅 libres" if mode == "libres" else "🔄 turnos"),
                reply_markup=self.compare_keyboard(st))
            return
        if data.startswith("send:"):
            st.send = data.split(":", 1)[1]
            self.save_state()
            await q.edit_message_text("Formato de envío guardado ✅",
                                      reply_markup=self.quality_keyboard(st))
            return
        if data == "close":
            await q.edit_message_reply_markup(reply_markup=None)
            return


def get_token_from_settings():
    conn = get_db()
    try:
        row = conn.execute("SELECT value FROM settings WHERE key = 'telegram_bot_token'").fetchone()
    finally:
        conn.close()
    return (row["value"] if row else "").strip()


def start_bot_thread():
    token = get_token_from_settings()
    if not token:
        log.info("Token de Telegram no configurado; bot desactivado.")
        return None
    runtime = BotRuntime(token)
    log.info("Iniciando bot de Telegram…")

    def run():
        while True:
            try:
                runtime.app.run_polling(
                    allowed_updates=Update.ALL_TYPES,
                    drop_pending_updates=True,
                    close_loop=False,
                )
                return
            except Conflict:
                log.warning("Conflicto con otra instancia del bot; reintentando en 10s…")
                time.sleep(10)
            except Exception:
                log.exception("Error en el polling del bot; reintentando en 15s…")
                time.sleep(15)

    t = threading.Thread(target=run, name="telegram-bot", daemon=True)
    t.start()
    return runtime
