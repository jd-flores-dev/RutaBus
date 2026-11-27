# Análisis de las pruebas de rendimiento

**Corrida oficial (v0.4.0 completa):** `rendimiento/resultados/20261127-143523/`, 42 corridas:
2 configuraciones × (4 niveles del escenario A + 3 del escenario B) × 3 repeticiones, con el sistema
final (outbox, RabbitMQ y worker activos). La tabla completa está en `tabla-rendimiento.md` y las
figuras en `figuras/`.

Como comparación se usa la corrida de la Etapa 6 (`20261127-110254/`), hecha cuando el sistema aún
no tenía RabbitMQ ni el worker.

**Entorno:** PC de pruebas (Windows, 8 hilos, 8 GB RAM), con 0.8 GB libres al iniciar,
plan de energía Equilibrado y la PC conectada a la corriente. Docker Desktop usa una
VM WSL2 de 3.7 GB. Cada instancia de reservas tiene 1 CPU y 512 MB; PostgreSQL, 1 CPU y 512 MB;
RabbitMQ, 0.5 CPU y 400 MB; el worker, 0.5 CPU y 384 MB. El cliente de carga corre en la misma PC.

## Resultados principales

1. **Exclusividad y estabilidad bajo carga.** En las 42 corridas: 0 errores (5xx o timeouts),
   0 retenciones huérfanas y 0 asientos con dos reservas activas (`control.csv`). Al terminar, el
   outbox quedó sin eventos pendientes.
2. **Escenario A (capacidad sin contención): ganancia modesta, de 1.01× a 1.19×.**
   Con 100 usuarios, 1051 ± 18 sol/s con una instancia y 1250 ± 32 con dos.
   La latencia p95 con 10 usuarios baja de 47.0 a 30.1 ms.
3. **Escenario B (pagos con semáforo): con dos instancias se confirma el doble.**
   Con 50 usuarios, 7.2 ± 0.6 confirmaciones/s con una instancia y 14.8 ± 0.1 con dos (2.06×).
   La latencia media de confirmar baja de 4.7 s a 3.1 s.

## Por qué el escenario A casi no escala: el cuello de botella se mueve

CPU media de cada contenedor durante el escenario A (`recursos.csv`; 100 % = 1 CPU):

| Usuarios | 1 instancia: reservas-1 | 1 instancia: postgres | 2 instancias: reservas-1 / reservas-2 | 2 instancias: postgres |
|---:|---:|---:|---:|---:|
| 10 | 83 % | 67 % | 59 % / 61 % | 71 % |
| 50 | 86 % | 64 % | 73 % / 73 % | **97 %** |
| 100 | 87 % | 71 % | 63 % / 68 % | 88 % |

- Con **1 instancia**, el límite es esa instancia: llega a 83-87 % de su CPU.
- Con **2 instancias**, cada una queda en 59-73 % y el límite pasa a la **base de datos compartida**
  (hasta 97 % de su CPU). Todas las operaciones del escenario A son transacciones cortas en PostgreSQL,
  que es una sola copia con 1 CPU. Además, el cliente de carga compite por los mismos 8 hilos.
- **Conclusión para el informe:** duplicar las instancias sin escalar la base solo traslada el
  cuello de botella. Es el comportamiento esperado de una arquitectura con una base de datos
  como única fuente de verdad, y está en la lista de límites declarados del proyecto.

Con 1 usuario, dos instancias rinden un 8 % menos (278 contra 303 sol/s). Con un solo cliente
secuencial no hay paralelismo que aprovechar, y el reparto por turnos alterna entre dos JVM.

## Por qué el escenario B sí escala

El escenario B casi no usa CPU (3-8 % en cada contenedor, incluidos RabbitMQ y el worker que procesan
cada venta): su límite es el **semáforo de 3 pagos por instancia** con 400 ms por pago, es decir,
como máximo unas 7.5 confirmaciones/s por instancia. Con una instancia se miden 7.2/s, cerca de ese
techo; con dos, el techo teórico es 15/s y se miden 14.8/s.

Enviar cada venta a RabbitMQ y procesarla en el worker no cambió estos números: el outbox se publica
fuera de la transacción de la venta.

## Comparación con la corrida de la Etapa 6

| Escenario | Usuarios | Etapa 6: 1 → 2 instancias | Final: 1 → 2 instancias |
|---|---:|---|---|
| A (sol/s) | 50 | 1185 → 1358 (1.15×) | 1078 → 1236 (1.15×) |
| A (sol/s) | 100 | 1197 → 1330 (1.11×) | 1051 → 1250 (1.19×) |
| B (conf/s) | 50 | 6.6 → 14.3 (2.2×) | 7.2 → 14.8 (2.06×) |

- **Se mantienen las conclusiones:** ganancia pequeña en A por el cuello de botella en PostgreSQL y
  casi el doble en B, limitado por el semáforo.
- **Los valores absolutos de A son entre 8 % y 17 % más bajos en la corrida final.** La causa más
  probable es que el sistema final tiene dos contenedores más (RabbitMQ y el worker) que comparten los
  mismos 8 hilos de la PC, y que cada instancia consulta el outbox una vez por segundo. Las dos
  corridas tienen el mismo plan de energía y una memoria libre similar (0.8 GB).
- Por eso **las cifras del informe son las de la corrida final**: corresponden al sistema que se entrega.

## Límites de la medición

- Generador de carga y sistema en la misma PC: los números son relativos a este equipo.
- Los límites de CPU y memoria por contenedor son artificiales y fijos para que la comparación sea justa.
- El escenario B incluye una demora de pago simulada; no mide un proveedor de pagos real.
- Con 0.8 GB de RAM libres, Windows comprime memoria durante la prueba; afecta por igual a las
  dos configuraciones porque su orden se alterna en cada repetición.
