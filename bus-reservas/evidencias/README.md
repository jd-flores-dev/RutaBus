# Evidencias

Los clientes Java guardan aquí resultados con fecha de cada ejecución.
El navegador descarga el JSON a la carpeta de descargas del equipo.

- laboratorio-*.json: seis escenarios, métricas y eventos completos.
- concurrencia-*.txt: solicitudes reales al inventario y resumen de respuestas.
- Los archivos fechados el 16 de octubre corresponden a versiones anteriores.
- Los archivos fechados el 19 de octubre pertenecen a la verificación de v0.3.0.
- Los archivos fechados el 27 de noviembre son la primera verificación en Windows
  (JDK 24), ejecutada con los .bat. Ver docs/VERIFICACION.md.
- concurrencia-20261127-101902-367.txt y -378.txt (Etapa 3): dos clientes a la vez,
  50 solicitudes cada uno, contra dos instancias (18081 y 18082) con el perfil
  postgres y la misma base. Entre ambos: 1 respuesta 201 y 99 respuestas 409.
- Etapa 5 (Docker Compose, dos instancias detrás de Nginx):
  - concurrencia-20261127-103424-263.txt: 100 solicitudes por Nginx, 1 respuesta 201
    y 99 respuestas 409, atendidas 50 por reservas-1 y 50 por reservas-2.
  - laboratorio-20261127-103428-559.json: las 6 demostraciones por Nginx.
  - failover-20261127-103521.*: reservas-1 detenida con docker stop bajo carga
    (20 usuarios, 40 s). 5,356 solicitudes, 0 fallas, 0 duplicados.
  - failover-20261127-103645.*: reservas-1 detenida con docker kill. 6,736 solicitudes,
    11 fallas (9 respuestas 502 y 2 sin respuesta) en unos 140 ms, y 0 duplicados.
    Los 11 409 posteriores son retenciones cuyo resultado el cliente no llegó a conocer:
    quedaron activas hasta vencer, sin duplicar asientos.
  - Los .csv tienen cada solicitud: ms desde el inicio, operación, estado e instancia.

Los tiempos son propios de la máquina y la carga de esa ejecución.
Para el informe del grupo, genera tus propias evidencias y capturas en el
entorno donde sustentarás. Los datos utilizados son de muestra.
