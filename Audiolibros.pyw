"""Audiolibros para PC: la app de Windows que genera los audiolibros para el Aura (o cualquier Android).

Corre el servidor y muestra una ventana con lo que está pasando. Con --oculto arranca sin ventana
(así arranca con Windows); abrirla de nuevo muestra la ventana de la que ya está andando.
"""

import json
import os
import socket
import sys
import threading
import time
import urllib.request
import webbrowser
from pathlib import Path

RAIZ = Path(__file__).resolve().parent
os.chdir(RAIZ)
sys.path.insert(0, str(RAIZ))
if sys.stdout is None or sys.executable.lower().endswith("pythonw.exe"):
    registro = open(RAIZ / "servidor.log", "a", encoding="utf-8", buffering=1)
    sys.stdout = sys.stderr = registro

PUERTO = 8765
INICIO = Path(os.environ.get("APPDATA", "")) / "Microsoft" / "Windows" / "Start Menu" / "Programs" / "Startup"
ACCESO_INICIO = INICIO / "Audiolibros.lnk"


def ya_esta_andando() -> bool:
    try:
        with urllib.request.urlopen(f"http://127.0.0.1:{PUERTO}/api/estado", timeout=1.5) as r:
            return json.load(r).get("app") == "audiolibros"
    except Exception:
        return False


def pedir_ventana():
    try:
        urllib.request.urlopen(urllib.request.Request(f"http://127.0.0.1:{PUERTO}/api/ventana", method="POST"), timeout=2)
    except Exception:
        pass


def ip_local() -> str:
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.connect(("192.168.255.255", 1))  # no manda nada: solo elige la interfaz de la red de casa
        return s.getsockname()[0]
    except Exception:
        return "127.0.0.1"
    finally:
        s.close()


def red_permitida() -> bool:
    """¿Puede el Aura conectarse? Hace falta la regla del firewall y que el Wi-Fi sea red privada."""
    import subprocess

    orden = ("$r = Get-NetFirewallRule -DisplayName 'Audiolibros (app)' -ErrorAction SilentlyContinue;"
             "$p = Get-NetConnectionProfile | Where-Object NetworkCategory -eq 'Public';"
             "if ($r -and -not $p) { 'si' } else { 'no' }")
    try:
        r = subprocess.run(["powershell", "-NoProfile", "-Command", orden], capture_output=True, text=True,
                           creationflags=0x08000000, timeout=20)
        return r.stdout.strip() == "si"
    except Exception:
        return True  # si no se puede saber, no molestar


def arrancar_servidor():
    import uvicorn

    import servidor

    config = uvicorn.Config(servidor.app, host="0.0.0.0", port=PUERTO, log_level="warning")
    hilo = threading.Thread(target=uvicorn.Server(config).run, daemon=True)
    hilo.start()
    return servidor


def acceso_directo(destino: Path, argumentos: str):
    """Crea un acceso directo .lnk con PowerShell (sin librerías extra)."""
    import subprocess

    pythonw = Path(sys.executable).with_name("pythonw.exe")
    icono = RAIZ / "icono.ico"
    orden = (
        "$s=New-Object -ComObject WScript.Shell;"
        f"$l=$s.CreateShortcut('{destino}');"
        f"$l.TargetPath='{pythonw}';"
        f"$l.Arguments='\"{RAIZ / 'Audiolibros.pyw'}\" {argumentos}';"
        f"$l.WorkingDirectory='{RAIZ}';"
        f"$l.IconLocation='{icono}';"
        "$l.Save()"
    )
    subprocess.run(["powershell", "-NoProfile", "-Command", orden], creationflags=0x08000000, check=False)


class Ventana:
    def __init__(self, servidor, oculta: bool):
        import tkinter as tk

        self.tk = tk
        self.servidor = servidor
        self.raiz = tk.Tk()
        self.raiz.title("Audiolibros para PC")
        self.raiz.geometry("460x500")
        self.raiz.minsize(420, 380)
        self.raiz.configure(bg="white")
        try:
            self.raiz.iconbitmap(str(RAIZ / "icono.ico"))
        except Exception:
            pass
        self.raiz.protocol("WM_DELETE_WINDOW", self.esconder)

        fuente = ("Segoe UI", 11)
        marco = tk.Frame(self.raiz, bg="white", padx=18, pady=14)
        marco.pack(fill="both", expand=True)
        tk.Label(marco, text="Audiolibros", font=("Segoe UI", 18, "bold"), bg="white").pack(anchor="w")
        tk.Label(marco, text="Genera los audiolibros que pides desde el Aura.\nDeja esta compu prendida y en el mismo Wi-Fi.",
                 font=("Segoe UI", 10), fg="#555", bg="white", justify="left").pack(anchor="w", pady=(0, 10))

        self.estado = tk.StringVar(value="Arrancando…")
        self.trabajo = tk.StringVar(value="")
        self.aura = tk.StringVar(value="")
        self.datos = tk.StringVar(value="")
        tk.Label(marco, textvariable=self.estado, font=("Segoe UI", 12, "bold"), bg="white", anchor="w").pack(fill="x")
        tk.Label(marco, textvariable=self.trabajo, font=fuente, bg="white", anchor="w", justify="left", wraplength=410).pack(fill="x", pady=(4, 0))
        self.barra = tk.Canvas(marco, height=10, bg="#e6e6e6", highlightthickness=0)
        self.barra.pack(fill="x", pady=(6, 10))
        tk.Label(marco, textvariable=self.aura, font=fuente, bg="white", anchor="w").pack(fill="x")
        tk.Label(marco, textvariable=self.datos, font=("Segoe UI", 10), fg="#555", bg="white", anchor="w", justify="left").pack(fill="x", pady=(4, 10))

        # Aviso del paso que falta: el permiso de red (solo se ve si falta).
        self.aviso = tk.Frame(marco, bg="white", highlightbackground="black", highlightthickness=2, padx=10, pady=8)
        tk.Label(self.aviso, text="Falta un paso: el Aura todavía no puede conectarse a esta compu.",
                 font=("Segoe UI", 10, "bold"), bg="white", wraplength=390, justify="left").pack(anchor="w")
        tk.Button(self.aviso, text="Permitir que el Aura se conecte", font=fuente, command=self.permitir_red).pack(anchor="w", pady=(6, 0))
        self.aviso_lugar = tk.Frame(marco, bg="white")
        self.aviso_lugar.pack(fill="x")
        self.revisar_red()

        self.con_windows = tk.BooleanVar(value=ACCESO_INICIO.exists())
        tk.Checkbutton(marco, text="Arrancar con Windows (sin ventana)", variable=self.con_windows, command=self.cambiar_inicio,
                       font=fuente, bg="white", activebackground="white").pack(anchor="w")
        botones = tk.Frame(marco, bg="white")
        botones.pack(fill="x", pady=(10, 0))
        tk.Button(botones, text="Página para bajar la app del Aura", font=fuente, command=self.abrir_pagina).pack(side="left")
        tk.Button(botones, text="Cerrar del todo", font=fuente, command=self.salir).pack(side="right")

        if oculta:
            self.raiz.withdraw()
        self.actualizar()

    def actualizar(self):
        s = self.servidor
        if s.pedir_ventana.is_set():
            s.pedir_ventana.clear()
            self.mostrar()
        try:
            e = s.estado()
        except Exception:
            e = None
        if e:
            t = e.get("trabajo")
            if t:
                self.estado.set("Generando audio")
                self.trabajo.set(f"{t['libro']}\nCapítulo {t['n']} de {t['total']}: {t['capitulo']}"
                                 + (f"\nEn espera: {e['en_cola']} capítulos más" if e["en_cola"] else ""))
                progreso = t["progreso"]
            else:
                self.estado.set("Listo, esperando pedidos del Aura")
                self.trabajo.set("")
                progreso = 0
            ancho = self.barra.winfo_width()
            self.barra.delete("all")
            if progreso:
                self.barra.create_rectangle(0, 0, ancho * progreso, 10, fill="black", width=0)
            u = e.get("ultimo_dispositivo")
            if u:
                hace = int(time.time() - u["cuando"])
                cuando = "ahora" if hace < 15 else f"hace {hace // 60} min" if hace < 3600 else f"hace {hace // 3600} h"
                self.aura.set(f"Aura conectado: {u['ip']} ({cuando})")
            else:
                self.aura.set("Todavía no se conectó ningún Aura.")
            motor = e["dispositivo"] if e["dispositivo"] != "sin cargar" else "se elige al primer pedido"
            self.datos.set(f"Dirección de esta compu: {ip_local()}:{PUERTO}\nConvierte con: {motor}")
        self.raiz.after(1500, self.actualizar)

    def revisar_red(self):
        def revisar():
            ok = red_permitida()
            self.raiz.after(0, lambda: self.mostrar_aviso(not ok))
        threading.Thread(target=revisar, daemon=True).start()

    def mostrar_aviso(self, falta: bool):
        if falta:
            self.aviso.pack(in_=self.aviso_lugar, fill="x", pady=(0, 10))
        else:
            self.aviso.pack_forget()

    def permitir_red(self):
        """Pide permiso de administrador (Windows pregunta) y corre permitir-red.ps1."""
        import subprocess

        orden = (f"Start-Process powershell -Verb RunAs -Wait -WindowStyle Hidden -ArgumentList "
                 f"'-NoProfile -ExecutionPolicy Bypass -File \"{RAIZ / 'permitir-red.ps1'}\"'")

        def correr():
            subprocess.run(["powershell", "-NoProfile", "-Command", orden], creationflags=0x08000000, check=False)
            ok = red_permitida()
            self.raiz.after(0, lambda: self.mostrar_aviso(not ok))
        threading.Thread(target=correr, daemon=True).start()

    def cambiar_inicio(self):
        if self.con_windows.get():
            acceso_directo(ACCESO_INICIO, "--oculto")
        else:
            ACCESO_INICIO.unlink(missing_ok=True)

    def abrir_pagina(self):
        webbrowser.open(f"http://{ip_local()}:{PUERTO}/")

    def mostrar(self):
        self.raiz.deiconify()
        self.raiz.lift()
        self.raiz.focus_force()

    def esconder(self):
        # Cerrar la ventana no corta el trabajo: la app sigue generando en segundo plano.
        self.raiz.withdraw()

    def salir(self):
        from tkinter import messagebox

        if messagebox.askyesno("Audiolibros", "¿Cerrar del todo? El Aura no podrá pedir audiolibros hasta que la abras de nuevo."):
            self.raiz.destroy()
            os._exit(0)

    def correr(self):
        self.raiz.mainloop()


def main():
    oculta = "--oculto" in sys.argv
    if ya_esta_andando():
        if not oculta:
            pedir_ventana()
        return
    servidor = arrancar_servidor()
    for _ in range(50):  # esperar a que el servidor atienda
        if ya_esta_andando():
            break
        time.sleep(0.2)
    Ventana(servidor, oculta).correr()


if __name__ == "__main__":
    main()
