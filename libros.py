"""Lee EPUB y PDF y los separa en capítulos de texto listo para leer en voz alta."""

import re
from pathlib import Path

MINIMO_CARACTERES = 80  # menos que esto es una portada o una página en blanco


def limpiar(texto: str) -> str:
    texto = texto.replace("\xa0", " ").replace("­", "")
    lineas = [re.sub(r"[ \t]+", " ", l).strip() for l in texto.splitlines()]
    parrafos, actual = [], []
    for linea in lineas:
        if not linea:
            if actual:
                parrafos.append(" ".join(actual))
                actual = []
        else:
            actual.append(linea)
    if actual:
        parrafos.append(" ".join(actual))
    return "\n\n".join(p for p in parrafos if p)


def puntaje_idioma(texto: str) -> tuple[int, int]:
    """Cuántas palabras comunes del español y del inglés hay en una muestra del texto."""
    muestra = " ".join([texto[:15000], texto[len(texto) // 2:len(texto) // 2 + 15000]]).lower()
    palabras = re.findall(r"[a-záéíóúñü]+", muestra)
    es = sum(p in {"el", "la", "de", "que", "y", "los", "las", "una", "por", "con", "para", "del",
                   "se", "es", "en", "un", "su", "al", "como", "más", "pero", "sus"} for p in palabras)
    en = sum(p in {"the", "and", "of", "to", "is", "was", "that", "with", "for", "his", "her", "you",
                   "it", "in", "are", "this", "be", "which", "by", "as", "on", "from"} for p in palabras)
    return es, en


def detectar_idioma(texto: str) -> str:
    es, en = puntaje_idioma(texto)
    return "es" if es >= en else "en"


def _idioma(valor: str | None, texto: str) -> str:
    """Manda el texto (los metadatos suelen estar mal); los metadatos solo desempatan."""
    es, en = puntaje_idioma(texto)
    if es + en >= 30 and max(es, en) >= 1.5 * min(es, en):
        return "es" if es > en else "en"
    if valor and valor.lower()[:2] in ("es", "en"):
        return valor.lower()[:2]
    return "es" if es >= en else "en"


def leer_epub(ruta: Path) -> dict:
    from bs4 import BeautifulSoup
    from ebooklib import ITEM_DOCUMENT, epub

    libro = epub.read_epub(str(ruta), {"ignore_ncx": False})

    def meta(campo):
        valores = libro.get_metadata("DC", campo)
        return valores[0][0].strip() if valores and valores[0][0] else None

    titulos_indice: dict[str, str] = {}

    def agregar(enlace):
        href = (getattr(enlace, "href", "") or "").split("#")[0]
        titulo = (getattr(enlace, "title", "") or "").strip()
        if href and titulo:
            titulos_indice.setdefault(href, titulo)

    def recorrer(items):
        for item in items:
            if isinstance(item, (tuple, list)):
                seccion, hijos = item[0], item[1]
                agregar(seccion)
                recorrer(hijos)
            else:
                agregar(item)

    recorrer(libro.toc)

    capitulos: list[dict] = []
    for idref, _ in libro.spine:
        item = libro.get_item_with_id(idref)
        if item is None or item.get_type() != ITEM_DOCUMENT:
            continue
        if isinstance(item, epub.EpubNav) or "nav" in (getattr(item, "properties", None) or []):
            continue  # el índice no se lee en voz alta
        sopa = BeautifulSoup(item.get_content(), "html.parser")
        for etiqueta in sopa(["script", "style", "head"]):
            etiqueta.decompose()
        # Cada bloque en su propio párrafo
        for bloque in sopa.find_all(["p", "div", "h1", "h2", "h3", "h4", "h5", "h6", "li", "blockquote", "br"]):
            bloque.insert_before("\n\n")
            bloque.insert_after("\n\n")
        texto = limpiar(sopa.get_text())
        nombre = item.get_name()
        titulo = titulos_indice.get(nombre)

        if titulo is None and capitulos and titulos_indice:
            # Archivo de continuación de un capítulo partido en varios archivos
            capitulos[-1]["texto"] += "\n\n" + texto
            continue
        if len(texto) < MINIMO_CARACTERES:
            continue
        if titulo is None:
            encabezado = sopa.find(["h1", "h2", "h3"])
            titulo = encabezado.get_text(" ", strip=True) if encabezado else None
        capitulos.append({"titulo": titulo or f"Sección {len(capitulos) + 1}", "texto": texto})

    capitulos = [c for c in capitulos if len(c["texto"]) >= MINIMO_CARACTERES]
    todo = "\n".join(c["texto"] for c in capitulos[:5])
    return {
        "titulo": meta("title") or ruta.stem,
        "autor": meta("creator") or "",
        "idioma": _idioma(meta("language"), todo),
        "capitulos": capitulos,
    }


def _texto_pdf(pagina) -> str:
    crudo = pagina.get_text("text")
    lineas = []
    for linea in crudo.splitlines():
        l = linea.strip()
        if re.fullmatch(r"\d{1,4}", l):  # número de página
            continue
        lineas.append(l)
    largos = sorted(len(l) for l in lineas if l)
    tipico = largos[len(largos) * 3 // 4] if largos else 0
    partes = []
    for i, l in enumerate(lineas):
        if not l:
            partes.append("\n\n")
            continue
        partes.append(l)
        if i + 1 == len(lineas):
            break
        if l.endswith("-") and re.search(r"\w-$", l):
            partes[-1] = l[:-1]  # palabra cortada con guion
        elif re.search(r"[.!?:»\"”…]$", l) or (tipico and len(l) < tipico * 0.6):
            # Fin de oración o línea corta (título o última línea): termina el párrafo.
            partes.append("\n\n")
        else:
            partes.append(" ")
    return "".join(partes)


def _juntar_paginas(paginas: list[str], desde: int, hasta: int) -> tuple[str, list[int]]:
    """Texto de un rango de páginas y, para cada párrafo, en qué página está (1 = primera)."""
    parrafos, en_pagina = [], []
    for numero in range(desde, hasta):
        limpio = limpiar(paginas[numero])
        for parrafo in limpio.split("\n\n"):
            if parrafo:
                parrafos.append(parrafo)
                en_pagina.append(numero + 1)
    return "\n\n".join(parrafos), en_pagina


def leer_pdf(ruta: Path, paginas_por_parte: int = 15) -> dict:
    import pymupdf

    with pymupdf.open(str(ruta)) as doc:
        paginas = [_texto_pdf(p) for p in doc]
        indice = doc.get_toc(simple=True)
        meta = doc.metadata or {}
    total = sum(len(p) for p in paginas)
    if total < 100 * max(1, len(paginas)) * 0.2:
        raise ValueError(
            "Este PDF no tiene texto (parece escaneado). Hay que pasarlo antes por un reconocimiento de texto (OCR)."
        )

    inicios: list[tuple[int, str]] = []
    if indice:
        nivel = min(e[0] for e in indice)
        entradas = [e for e in indice if e[0] == nivel and e[2] >= 1]
        if len(entradas) < 2 and any(e[0] == nivel + 1 for e in indice):
            entradas = [e for e in indice if e[0] <= nivel + 1 and e[2] >= 1]
        vistos = set()
        for _, titulo, pagina in entradas:
            if pagina not in vistos:
                vistos.add(pagina)
                inicios.append((pagina - 1, titulo.strip()))
        inicios.sort()

    capitulos = []
    if len(inicios) >= 2:
        if inicios[0][0] > 0:
            inicios.insert(0, (0, "Inicio"))
        for i, (desde, titulo) in enumerate(inicios):
            hasta = inicios[i + 1][0] if i + 1 < len(inicios) else len(paginas)
            texto, en_pagina = _juntar_paginas(paginas, desde, hasta)
            if len(texto) >= MINIMO_CARACTERES:
                capitulos.append({"titulo": titulo or f"Parte {i + 1}", "texto": texto, "paginas": en_pagina})
    else:
        for desde in range(0, len(paginas), paginas_por_parte):
            hasta = min(desde + paginas_por_parte, len(paginas))
            texto, en_pagina = _juntar_paginas(paginas, desde, hasta)
            if len(texto) >= MINIMO_CARACTERES:
                capitulos.append({"titulo": f"Páginas {desde + 1}–{hasta}", "texto": texto, "paginas": en_pagina})

    todo = "\n".join(c["texto"] for c in capitulos[:5])
    return {
        "titulo": (meta.get("title") or "").strip() or ruta.stem,
        "autor": (meta.get("author") or "").strip(),
        "idioma": detectar_idioma(todo),
        "capitulos": capitulos,
    }


def leer_libro(ruta: Path, nombre: str | None = None) -> dict:
    """nombre: el nombre original del archivo, para el título si el libro no trae uno."""
    extension = ruta.suffix.lower()
    if extension == ".epub":
        datos = leer_epub(ruta)
    elif extension == ".pdf":
        datos = leer_pdf(ruta)
    else:
        raise ValueError("Solo se aceptan archivos EPUB o PDF.")
    if nombre and datos["titulo"] == ruta.stem:
        # Sin título adentro: el nombre del archivo, sin el número de orden ("03 - ").
        import re
        datos["titulo"] = re.sub(r"^\d{1,3}\s*[-.)]\s*", "", Path(nombre).stem).strip() or Path(nombre).stem
    return datos
