"""Graficos y tabla de rendimiento de RutaBus a partir de resumen.csv.

    .venv\\Scripts\\python.exe -I rendimiento\\graficos.py rendimiento\\resultados\\<fecha>

Genera en docs/informe/figuras/ (PNG 300 dpi y SVG, ancho de una columna IEEE):
  fig1-latencia-media   escenario A, latencia media por solicitud
  fig2-latencia-p95     escenario A, percentil 95
  fig3-throughput       escenario A, solicitudes completadas por segundo
  fig4-tasa-error       escenario A, 5xx y sin respuesta (%)
  fig5-confirmaciones   escenario B, confirmaciones por segundo (semaforo de pagos)
y docs/informe/tabla-rendimiento.md. Cada punto es la media de las repeticiones;
las barras de error son +/- 1 desviacion estandar entre repeticiones.
"""
import csv
import statistics
import sys
from collections import defaultdict
from pathlib import Path

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt  # noqa: E402

RAIZ = Path(__file__).resolve().parent.parent
FIGURAS = RAIZ / "docs" / "informe" / "figuras"
TABLA = RAIZ / "docs" / "informe" / "tabla-rendimiento.md"

# Paleta de referencia (modo claro), slots 1 y 2: validados para daltonismo y contraste.
# Cada serie lleva ademas marcador y trazo propios: se distinguen tambien impresas en gris.
SERIES = {
    "2-instancias": {"color": "#2a78d6", "marcador": "o", "trazo": "-", "nombre": "2 instancias"},
    "1-instancia": {"color": "#eb6834", "marcador": "s", "trazo": "--", "nombre": "1 instancia"},
}
SUPERFICIE = "#fcfcfb"
TINTA = "#0b0b0b"
TINTA_2 = "#52514e"
REJILLA = "#e4e3df"

plt.rcParams.update({
    "font.family": "DejaVu Sans",
    "font.size": 8,
    "axes.titlesize": 9,
    "axes.labelsize": 8,
    "axes.edgecolor": TINTA_2,
    "axes.labelcolor": TINTA,
    "axes.facecolor": SUPERFICIE,
    "figure.facecolor": SUPERFICIE,
    "xtick.color": TINTA_2,
    "ytick.color": TINTA_2,
    "svg.fonttype": "none",  # el texto del SVG sigue siendo texto
})


def leer(resumen: Path):
    """{(config, escenario, operacion, usuarios): [filas de cada repeticion]}"""
    grupos = defaultdict(list)
    with resumen.open(encoding="utf-8") as f:
        for fila in csv.DictReader(f):
            clave = (fila["config"], fila["escenario"], fila["operacion"], int(fila["usuarios"]))
            grupos[clave].append(fila)
    return grupos


def media_sd(filas, campo, escala=1.0):
    valores = [float(f[campo]) * escala for f in filas]
    sd = statistics.stdev(valores) if len(valores) > 1 else 0.0
    return statistics.mean(valores), sd, len(valores)


def niveles(grupos, escenario, operacion):
    return sorted({u for (c, e, o, u) in grupos if e == escenario and o == operacion})


def figura(grupos, escenario, operacion, campo, titulo, etiqueta_y, archivo, escala=1.0, formato="{:.0f}"):
    usuarios = niveles(grupos, escenario, operacion)
    if not usuarios:
        return None
    fig, ax = plt.subplots(figsize=(3.5, 2.5), dpi=300)
    x = list(range(len(usuarios)))  # niveles discretos, igual separados (el eje no es lineal)
    techo = 0.0
    finales = []  # (x, y, texto) del ultimo punto de cada serie, para la etiqueta directa
    for config, estilo in SERIES.items():
        puntos = [media_sd(grupos[(config, escenario, operacion, u)], campo, escala)
                  if (config, escenario, operacion, u) in grupos else None for u in usuarios]
        xs = [i for i, p in zip(x, puntos) if p]
        ys = [p[0] for p in puntos if p]
        sds = [p[1] for p in puntos if p]
        if not xs:
            continue
        techo = max(techo, max(y + s for y, s in zip(ys, sds)))
        ax.errorbar(xs, ys, yerr=sds, color=estilo["color"], linestyle=estilo["trazo"], linewidth=1.5,
                    marker=estilo["marcador"], markersize=4.5, markeredgecolor=SUPERFICIE, markeredgewidth=0.8,
                    elinewidth=0.9, capsize=2.5, label=estilo["nombre"], zorder=3)
        finales.append((xs[-1], ys[-1], formato.format(ys[-1])))
    # Etiqueta directa en el ultimo punto: valor en tinta, no en el color de la serie.
    # Si dos valores quedan muy cerca, se separan verticalmente para que no se encimen.
    if techo > 0:
        separacion = techo * 1.15 * 0.08
        anterior = None
        for xf, yf, texto in sorted(finales, key=lambda f: f[1]):
            y_texto = yf if anterior is None else max(yf, anterior + separacion)
            anterior = y_texto
            ax.annotate(texto, (xf, yf), xytext=(xf + 0.09, y_texto), textcoords="data",
                        va="center", fontsize=7, color=TINTA_2)
    ax.set_xticks(x, [str(u) for u in usuarios])
    ax.set_xlim(-0.3, len(usuarios) - 0.55)
    ax.set_ylim(0, techo * 1.15 if techo > 0 else 1)
    ax.set_xlabel("Usuarios concurrentes")
    ax.set_ylabel(etiqueta_y)
    ax.set_title(titulo, loc="left", color=TINTA)
    ax.grid(axis="y", color=REJILLA, linewidth=0.6, zorder=0)
    ax.spines[["top", "right"]].set_visible(False)
    ax.tick_params(length=2)
    if techo == 0:
        ax.text(0.5, 0.5, "Ninguna corrida tuvo errores", transform=ax.transAxes, ha="center",
                va="center", color=TINTA_2, fontsize=8)
    ax.legend(frameon=False, loc="upper left", fontsize=7, handlelength=2.2)
    fig.tight_layout()
    FIGURAS.mkdir(parents=True, exist_ok=True)
    for extension in ("png", "svg"):
        fig.savefig(FIGURAS / f"{archivo}.{extension}")
    plt.close(fig)
    return archivo


def celda(grupos, clave, campo, escala=1.0, decimales=1):
    if clave not in grupos:
        return "-"
    m, sd, n = media_sd(grupos[clave], campo, escala)
    return f"{m:.{decimales}f} ± {sd:.{decimales}f}"


def tabla(grupos, carpeta: Path):
    lineas = [
        "# Resultados de rendimiento",
        "",
        f"Fuente: `{carpeta.relative_to(RAIZ).as_posix()}/resumen.csv`. Media ± desviación estándar",
        f"de {max(len(v) for v in grupos.values())} repeticiones por punto. Entorno en `entorno.txt` de esa carpeta.",
        "",
        "## Escenario A: consultar asientos, retener y liberar (sin contención)",
        "",
        "| Usuarios | Instancias | Latencia media (ms) | p95 (ms) | Throughput (sol/s) | Errores (%) | Throughput 2 / 1 |",
        "|---:|---:|---:|---:|---:|---:|---:|",
    ]
    for u in niveles(grupos, "A", "TOTAL"):
        uno, dos = ("1-instancia", "A", "TOTAL", u), ("2-instancias", "A", "TOTAL", u)
        ganancia = "-"
        if uno in grupos and dos in grupos:
            ganancia = f"{media_sd(grupos[dos], 'throughput_rps')[0] / media_sd(grupos[uno], 'throughput_rps')[0]:.2f}×"
        for clave, n in ((uno, 1), (dos, 2)):
            lineas.append(f"| {u} | {n} | {celda(grupos, clave, 'media_ms')} | {celda(grupos, clave, 'p95_ms')} | "
                          f"{celda(grupos, clave, 'throughput_rps')} | {celda(grupos, clave, 'tasa_error', 100, 2)} | "
                          f"{ganancia if n == 2 else ''} |")
    lineas += [
        "",
        "## Escenario B: retener y confirmar (semáforo de 3 pagos por instancia, 400 ms cada uno)",
        "",
        "| Usuarios | Instancias | Confirmaciones/s | Latencia de confirmar, media (ms) | p95 (ms) | Saturados 429 | Errores (%) |",
        "|---:|---:|---:|---:|---:|---:|---:|",
    ]
    for u in niveles(grupos, "B", "confirmar"):
        for config, n in (("1-instancia", 1), ("2-instancias", 2)):
            clave = (config, "B", "confirmar", u)
            lineas.append(f"| {u} | {n} | {celda(grupos, clave, 'throughput_rps')} | {celda(grupos, clave, 'media_ms')} | "
                          f"{celda(grupos, clave, 'p95_ms')} | {celda(grupos, clave, 'saturados_429', 1, 1)} | "
                          f"{celda(grupos, clave, 'tasa_error', 100, 2)} |")
    lineas += ["", "Errores = 5xx o sin respuesta (timeout de 10 s). Los 409 y 429 se cuentan aparte.", ""]
    TABLA.parent.mkdir(parents=True, exist_ok=True)
    TABLA.write_text("\n".join(lineas), encoding="utf-8")


def main():
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    carpeta = Path(sys.argv[1]).resolve()
    grupos = leer(carpeta / "resumen.csv")
    hechas = [
        figura(grupos, "A", "TOTAL", "media_ms", "Latencia media (escenario A)", "ms por solicitud", "fig1-latencia-media"),
        figura(grupos, "A", "TOTAL", "p95_ms", "Latencia p95 (escenario A)", "ms por solicitud", "fig2-latencia-p95"),
        figura(grupos, "A", "TOTAL", "throughput_rps", "Throughput (escenario A)", "solicitudes por segundo", "fig3-throughput"),
        figura(grupos, "A", "TOTAL", "tasa_error", "Tasa de errores (escenario A)", "% de solicitudes", "fig4-tasa-error",
               escala=100, formato="{:.2f}"),
        figura(grupos, "B", "confirmar", "throughput_rps", "Confirmaciones (escenario B)", "confirmaciones por segundo",
               "fig5-confirmaciones", formato="{:.1f}"),
    ]
    tabla(grupos, carpeta)
    print("Figuras:", ", ".join(h for h in hechas if h), "->", FIGURAS)
    print("Tabla:", TABLA)


if __name__ == "__main__":
    main()
