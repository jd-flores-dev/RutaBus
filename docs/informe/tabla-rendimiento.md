# Resultados de rendimiento

Fuente: `rendimiento/resultados/20261127-143523/resumen.csv`. Media ± desviación estándar
de 3 repeticiones por punto. Entorno en `entorno.txt` de esa carpeta.

## Escenario A: consultar asientos, retener y liberar (sin contención)

| Usuarios | Instancias | Latencia media (ms) | p95 (ms) | Throughput (sol/s) | Errores (%) | Throughput 2 / 1 |
|---:|---:|---:|---:|---:|---:|---:|
| 1 | 1 | 3.3 ± 0.4 | 5.7 ± 1.9 | 303.1 ± 37.6 | 0.00 ± 0.00 |  |
| 1 | 2 | 3.6 ± 0.2 | 6.2 ± 1.3 | 277.9 ± 16.1 | 0.00 ± 0.00 | 0.92× |
| 10 | 1 | 10.2 ± 0.5 | 47.0 ± 3.9 | 977.0 ± 42.9 | 0.00 ± 0.00 |  |
| 10 | 2 | 10.2 ± 0.9 | 30.1 ± 3.9 | 988.4 ± 81.5 | 0.00 ± 0.00 | 1.01× |
| 50 | 1 | 46.5 ± 3.4 | 84.4 ± 7.0 | 1077.6 ± 76.1 | 0.00 ± 0.00 |  |
| 50 | 2 | 40.5 ± 2.3 | 85.5 ± 2.5 | 1235.7 ± 67.2 | 0.00 ± 0.00 | 1.15× |
| 100 | 1 | 95.1 ± 1.6 | 144.6 ± 13.5 | 1050.6 ± 18.0 | 0.00 ± 0.00 |  |
| 100 | 2 | 80.0 ± 2.1 | 147.5 ± 9.3 | 1250.3 ± 32.4 | 0.00 ± 0.00 | 1.19× |

## Escenario B: retener y confirmar (semáforo de 3 pagos por instancia, 400 ms cada uno)

| Usuarios | Instancias | Confirmaciones/s | Latencia de confirmar, media (ms) | p95 (ms) | Saturados 429 | Errores (%) |
|---:|---:|---:|---:|---:|---:|---:|
| 1 | 1 | 2.4 ± 0.0 | 409.6 ± 1.1 | 419.7 ± 6.7 | 0.0 ± 0.0 | 0.00 ± 0.00 |
| 1 | 2 | 2.4 ± 0.0 | 408.6 ± 1.1 | 415.8 ± 0.8 | 0.0 ± 0.0 | 0.00 ± 0.00 |
| 10 | 1 | 7.2 ± 0.3 | 1376.4 ± 49.1 | 1662.4 ± 62.9 | 0.0 ± 0.0 | 0.00 ± 0.00 |
| 10 | 2 | 11.6 ± 1.0 | 864.1 ± 71.7 | 1215.5 ± 2.6 | 0.0 ± 0.0 | 0.00 ± 0.00 |
| 50 | 1 | 7.2 ± 0.6 | 4709.5 ± 25.0 | 6312.0 ± 580.0 | 0.0 ± 0.0 | 0.00 ± 0.00 |
| 50 | 2 | 14.8 ± 0.1 | 3070.0 ± 81.8 | 3649.8 ± 10.4 | 0.0 ± 0.0 | 0.00 ± 0.00 |

Errores = 5xx o sin respuesta (timeout de 10 s). Los 409 y 429 se cuentan aparte.
