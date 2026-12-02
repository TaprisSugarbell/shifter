# Shifter

Calendario de turnos personal (Flask + SQLite) con bot de Telegram opcional.

## Arrancar

```powershell
py -3 -m venv .venv
.venv\Scripts\pip install -r requirements.txt
.venv\Scripts\python app.py
```

Abre http://localhost:5050.

Variables opcionales: `SHIFTER_PORT` (5050), `SHIFTER_HOST` (0.0.0.0), `SHIFTER_DB_PATH`
y `SHIFTER_DEBUG=1`. El modo debug abre una consola que ejecuta código, así que úsalo
solo en tu PC.

`flask --app app run` arranca solo la web, sin el bot.

## Datos

- `data/shifter.db` es la base de datos. Se migra sola al arrancar.
- Tabla `users`: la ficha de cada persona (teléfono, email, Telegram, nº de empleado,
  fecha de alta y notas). Hay una fila por persona en `people`, se crea automáticamente
  y se borra al borrar la persona. Se edita desde **Editar persona → Ficha de usuario**.
  También se incluye al exportar e importar en JSON.

## Prueba rápida

```powershell
.venv\Scripts\python test_smoke.py
```

Trabaja sobre una copia de la base de datos, así que no toca tus datos.
