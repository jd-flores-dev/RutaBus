# Análisis de las pruebas de rendimiento (Etapa 6)

Datos: `rendimiento/resultados/20261127-110254/`, con 42 corridas: 2 configuraciones ×
(4 niveles del escenario A + 3 del escenario B) × 3 repeticiones. La tabla completa está en
`tabla-rendimiento.md` y las figuras en `figuras/`.

**Entorno:** PC de pruebas (Windows, 8 hilos, 8 GB RAM), con
el plan de energía Equilibrado, conectado a la corriente. Docker Desktop usa una VM WSL2 de 3.7 GB.
Cada instancia tiene 1 CPU y 512 MB, y PostgreSQL 1 CPU y 512 MB. El cliente de carga corre en la misma PC.

## Resultados principales

1. **Exclusividad y estabilidad bajo carga.** En las 42 corridas: 0 errores (5xx o timeouts),
   0 retenciones huérfanas y 0 asientos con dos reservas activas (`control.csv`).
2. **Escenario A (capacidad sin contención): ganancia modesta, de 1.08× a 1.15×.**
   Con 100 usuarios, 1197 ± 39 sol/s con una instancia y 1330 ± 11 con dos.
   La latencia p95 con 10 usuarios baja de 43.5 a 21.1 ms.
3. **Escenario B (pagos con semáforo): con dos instancias se confirma más del doble.**
   Con 50 usuarios, 6.6 ± 0.0 confirmaciones/s con una instancia y 14.3 ± 0.8 con dos (2.2×).
   La latencia media de confirmar baja de 4.7 s a 3.0 s.

## Por qué el escenario A casi no escala: el cuello de botella se mueve

CPU media de cada contenedor durante el escenario A (`recursos.csv`; 100 % = 1 CPU):

| Usuarios | 1 instancia: reservas-1 | 1 instancia: postgres | 2 instancias: reservas-1 / reservas-2 | 2 instancias: postgres |
|---:|---:|---:|---:|---:|
| 10 | 85 % | 64 % | 63 % / 63 % | 70 % |
| 50 | 92 % | 76 % | 69 % / 71 % | 89 % |
| 100 | 82 % | 70 % | 63 % / 67 % | 89 % |

- Con **1 instancia**, el límite es esa instancia: llega a 82-92 % de su CPU.
- Con **2 instancias**, cada una queda en 63-71 %, y el límite pasa a la **base de datos compartida**
  (89 % de su CPU). Todas las operaciones del escenario A son transacciones cortas en PostgreSQL,
  que es una sola copia con 1 CPU. Además, el cliente de carga compite por los mismos 8 hilos.
- **Conclusión para el informe:** duplicar las instancias sin escalar la base solo traslada el
  cuello de botella. Es el comportamiento esperado de una arquitectura con una base de datos
  como única fuente de verdad, y está en la lista de límites declarados del proyecto.

Con 1 usuario, 2 instancias rinden un 15 % menos (295 contra 348 sol/s). Con un solo cliente
secuencial no hay paralelismo que aprovechar, y el reparto por turnos alterna entre dos JVM.
Es un efecto pequeño, pero conviene mencionarlo.

## Por qué el escenario B sí escala

El escenario B casi no usa CPU (3-4 % en todos los contenedores): su límite es el **semáforo de
3 pagos por instancia** con 400 ms por pago, es decir, como máximo unas 7.5 confirmaciones/s
por instancia. Con una instancia se miden 7.4/s con 10 usuarios, prácticamente ese techo. Con dos
instancias el techo teórico es 15/s y se miden 14.3/s con 50 usuarios.

Con una instancia y 50 usuarios el ritmo baja a 6.6/s. Una explicación probable es que los
20 hilos de Tomcat quedan ocupados por confirmaciones que esperan el semáforo y las retenciones
esperan detrás. No se observaron respuestas 429: ninguna espera superó los 5 s del semáforo.

## Límites de la medición

- Generador de carga y sistema en la misma PC: los números son relativos a este equipo.
- Los límites de CPU y memoria por contenedor son artificiales y fijos para que la comparación sea justa.
- El escenario B incluye una demora de pago simulada; no mide un proveedor de pagos real.
- La corrida oficial del informe se repetirá en la Etapa 10, sobre la versión final con RabbitMQ.
