"""Prepara el texto para que Kokoro lo lea bien: símbolos y fórmulas simples en palabras."""

import re

PALABRAS = {
    "es": {
        "=": " igual a ", "≈": " aproximadamente ", "≠": " distinto de ", "≤": " menor o igual que ",
        "≥": " mayor o igual que ", "<": " menor que ", ">": " mayor que ", "±": " más o menos ",
        "+": " más ", "×": " por ", "·": " por ", "÷": " dividido ", "√": " raíz de ", "∞": " infinito ",
        "∫": " integral de ", "∑": " sumatoria de ", "∂": " derivada parcial de ", "∇": " nabla ",
        "→": " tiende a ", "°": " grados ", "%": " por ciento ", "²": " al cuadrado ", "³": " al cubo ",
        "π": " pi ", "θ": " theta ", "λ": " lambda ", "μ": " mu ", "σ": " sigma ", "Δ": " delta ",
        "Ω": " omega ", "ω": " omega ", "α": " alfa ", "β": " beta ", "γ": " gamma ", "δ": " delta ",
        "ε": " épsilon ", "φ": " fi ", "ψ": " psi ", "ρ": " ro ", "τ": " tau ", "η": " eta ", "κ": " kappa ",
        "ν": " nu ", "χ": " ji ", "ħ": " hache barra ",
    },
    "en": {
        "=": " equals ", "≈": " approximately ", "≠": " not equal to ", "≤": " less than or equal to ",
        "≥": " greater than or equal to ", "<": " less than ", ">": " greater than ", "±": " plus or minus ",
        "+": " plus ", "×": " times ", "·": " times ", "÷": " divided by ", "√": " square root of ",
        "∞": " infinity ", "∫": " integral of ", "∑": " sum of ", "∂": " partial ", "∇": " del ",
        "→": " goes to ", "°": " degrees ", "%": " percent ", "²": " squared ", "³": " cubed ",
        "π": " pi ", "θ": " theta ", "λ": " lambda ", "μ": " mu ", "σ": " sigma ", "Δ": " delta ",
        "Ω": " omega ", "ω": " omega ", "α": " alpha ", "β": " beta ", "γ": " gamma ", "δ": " delta ",
        "ε": " epsilon ", "φ": " phi ", "ψ": " psi ", "ρ": " rho ", "τ": " tau ", "η": " eta ", "κ": " kappa ",
        "ν": " nu ", "χ": " chi ", "ħ": " h bar ",
    },
}
POTENCIA = {"es": " a la ", "en": " to the "}
MENOS = {"es": " menos ", "en": " minus "}


def para_leer(texto: str, idioma: str) -> str:
    idioma = "es" if idioma.startswith("es") else "en"
    t = texto
    # x^2 → "x a la 2"; e^{-x} → "e a la -x"
    t = re.sub(r"\^\{([^}]{1,20})\}", lambda m: POTENCIA[idioma] + m.group(1) + " ", t)
    t = re.sub(r"\^(\S{1,6})", lambda m: POTENCIA[idioma] + m.group(1) + " ", t)
    # Signo menos entre números o letras sueltas: "a − b", "3 - 2" (no en palabras con guion)
    t = re.sub(r"(?<=[\w)])\s*[−–]\s*(?=[\w(])", MENOS[idioma], t)
    t = re.sub(r"(?<=\d)\s+-\s+(?=\d)", MENOS[idioma], t)
    for simbolo, palabra in PALABRAS[idioma].items():
        if simbolo in t:
            t = t.replace(simbolo, palabra)
    t = t.replace("_", " ")  # subíndices escritos con guion bajo
    t = re.sub(r"[{}\[\]|\\]", " ", t)
    return re.sub(r"\s{2,}", " ", t).strip()
