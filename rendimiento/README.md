# Pruebas de rendimiento

Comparan **1 instancia** contra **2 instancias** de reservas, ambas detrás de Nginx,
con 1, 10, 50 y 100 usuarios concurrentes y 3 repeticiones de cada punto.

## Antes de medir

1. Conecta la PC a la corriente y usa el plan de energía **Equilibrado** o **Alto rendimiento**.
2. Cierra programas pesados (navegador, IDE): el cliente de carga corre en la misma PC.
3. Levanta el sistema: `docker compose up -d --wait`.

## Ejecutar

```powershell
.\scripts\prueba-rendimiento.ps1 -Rapida   # comprobación de unos 2 minutos
.\scripts\prueba-rendimiento.ps1           # matriz completa, unos 35 minutos
```

La matriz **vacía `reserva`, `evento_outbox`, la cola de notificaciones y las tablas del worker**
(`notificacion`, `evento_procesado`) de Docker Compose antes de cada corrida,
para que todas empiecen en el mismo estado. El catálogo y las opiniones no se tocan.

## Qué se mide

| Escenario | Ciclo de cada usuario virtual | Para qué |
|---|---|---|
| A | consultar asientos → retener → liberar | Capacidad del sistema sin contención (cada ciclo usa un asiento libre distinto) |
| B | retener → confirmar (pago simulado de 400 ms) | Efecto del semáforo: 3 pagos simultáneos por instancia |

- Modelo cerrado: 1 hilo por usuario virtual, sin pausas entre ciclos.
- Tras cada cambio de configuración, 30 s de calentamiento de la JVM que se descartan.
  En cada corrida se descartan además 5 s de rampa y se miden 30 s.
- **Errores**: 5xx, timeouts de 10 s y fallos de conexión. Los 409 y 429 se cuentan aparte.
- El orden de las configuraciones se alterna entre repeticiones.

## Resultados

`resultados/<fecha>/` contiene `resumen.csv`, `control.csv`, `recursos.csv` y `entorno.txt`.
Los datos crudos por solicitud (`crudo/`) quedan solo en tu PC.

Gráficos y tabla para el informe (requiere Python 3 y matplotlib, una sola vez):

```powershell
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r rendimiento\requirements.txt
.\.venv\Scripts\python.exe -I rendimiento\graficos.py rendimiento\resultados\<fecha>
```

El script de la matriz los genera solo si existe `.venv`. Salen en `docs/informe/figuras/`
y `docs/informe/tabla-rendimiento.md`.

## Límite que se declara

El generador de carga y el sistema comparten la misma PC. Cada instancia tiene 1 CPU y
512 MB. Los números sirven para comparar configuraciones en este equipo, no como
capacidad de producción.
