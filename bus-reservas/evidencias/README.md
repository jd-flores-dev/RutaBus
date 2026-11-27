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

Los tiempos son propios de la máquina y la carga de esa ejecución.
Para el informe del grupo, genera tus propias evidencias y capturas en el
entorno donde sustentarás. Los datos utilizados son de muestra.
