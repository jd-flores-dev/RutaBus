# Resultados de rendimiento

Fuente: `rendimiento/resultados/20261127-110254/resumen.csv`. Media ± desviación estándar
de 3 repeticiones por punto. Entorno en `entorno.txt` de esa carpeta.

## Escenario A: consultar asientos, retener y liberar (sin contención)

| Usuarios | Instancias | Latencia media (ms) | p95 (ms) | Throughput (sol/s) | Errores (%) | Throughput 2 / 1 |
|---:|---:|---:|---:|---:|---:|---:|
| 1 | 1 | 2.9 ± 0.0 | 4.2 ± 0.1 | 348.3 ± 3.4 | 0.00 ± 0.00 |  |
| 1 | 2 | 3.4 ± 0.3 | 5.9 ± 1.7 | 295.0 ± 22.8 | 0.00 ± 0.00 | 0.85× |
| 10 | 1 | 9.1 ± 0.4 | 43.5 ± 9.0 | 1103.7 ± 47.5 | 0.00 ± 0.00 |  |
| 10 | 2 | 8.4 ± 0.1 | 21.1 ± 2.1 | 1189.4 ± 12.9 | 0.00 ± 0.00 | 1.08× |
| 50 | 1 | 42.2 ± 1.8 | 77.7 ± 6.5 | 1184.5 ± 50.4 | 0.00 ± 0.00 |  |
| 50 | 2 | 36.8 ± 2.4 | 79.4 ± 5.7 | 1358.4 ± 84.4 | 0.00 ± 0.00 | 1.15× |
| 100 | 1 | 83.5 ± 2.8 | 112.5 ± 3.0 | 1197.4 ± 39.3 | 0.00 ± 0.00 |  |
| 100 | 2 | 75.2 ± 0.6 | 122.5 ± 3.2 | 1330.2 ± 11.4 | 0.00 ± 0.00 | 1.11× |

## Escenario B: retener y confirmar (semáforo de 3 pagos por instancia, 400 ms cada uno)

| Usuarios | Instancias | Confirmaciones/s | Latencia de confirmar, media (ms) | p95 (ms) | Saturados 429 | Errores (%) |
|---:|---:|---:|---:|---:|---:|---:|
| 1 | 1 | 2.4 ± 0.0 | 407.0 ± 0.2 | 408.4 ± 0.1 | 0.0 ± 0.0 | 0.00 ± 0.00 |
| 1 | 2 | 2.4 ± 0.0 | 407.2 ± 0.2 | 408.8 ± 0.4 | 0.0 ± 0.0 | 0.00 ± 0.00 |
| 10 | 1 | 7.4 ± 0.0 | 1341.7 ± 0.4 | 1613.2 ± 0.6 | 0.0 ± 0.0 | 0.00 ± 0.00 |
| 10 | 2 | 11.5 ± 1.7 | 871.9 ± 116.3 | 1207.8 ± 1.6 | 0.0 ± 0.0 | 0.00 ± 0.00 |
| 50 | 1 | 6.6 ± 0.0 | 4699.4 ± 8.8 | 6705.2 ± 210.2 | 0.0 ± 0.0 | 0.00 ± 0.00 |
| 50 | 2 | 14.3 ± 0.8 | 3039.4 ± 173.9 | 4165.4 ± 932.4 | 0.0 ± 0.0 | 0.00 ± 0.00 |

Errores = 5xx o sin respuesta (timeout de 10 s). Los 409 y 429 se cuentan aparte.
