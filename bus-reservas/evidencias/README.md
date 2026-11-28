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
- Verificación final de la v0.4.0, desde cero (`docker compose down -v`):
  - e2e-20261127-123207.txt: primera prueba estricta de extremo a extremo.
  - failover-20261127-123258.*: `docker kill` bajo carga; 10,892 solicitudes,
    13 fallas en unos 150 ms y 0 duplicados.
  - e2e-20261127-123529.txt: prueba estricta final, después de las caídas de una
    instancia, RabbitMQ y el worker: 45 ventas = 45 eventos = 45 notificaciones.
  - laboratorio-20261127-123532-429.json: las 6 demostraciones por Nginx.
- e2e-20261127-205702.txt: prueba estricta de extremo a extremo tras las mejoras de interfaz,
  sobre volúmenes nuevos (10 ventas = 10 eventos = 10 notificaciones).

Los tiempos son propios de la máquina y la carga de esa ejecución.
Para el informe del grupo, genera tus propias evidencias y capturas en el
entorno donde sustentarás. Los datos utilizados son de muestra.
