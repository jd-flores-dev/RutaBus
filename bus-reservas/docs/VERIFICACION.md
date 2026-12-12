# Verificación

## v0.5.0 — cliente-servidor en red (11 de diciembre de 2026)

Mismo entorno que la v0.4.0: Docker Engine 29.9.3, Oracle JDK 24.0.1 en el host (compila con release 17).
Rama `feature/v0.5-cliente-servidor`, un commit por etapa. El detalle de cada etapa está en
[docs/plan-v0.5.md](../../docs/plan-v0.5.md), sección "Progreso".

| Etapa | Qué se verificó | Resultado |
|---|---|---|
| 0 | Color del asiento propio en el portal | 33 + 40 pruebas; revisión visual en los 3 temas |
| 1 | Servidor de sockets TCP y avisos entre instancias (`LISTEN/NOTIFY`) | 47 unitarias + 44 *IT; aviso de B a A en ~80 ms |
| 2 | Cliente de escritorio Swing | 18 pruebas; carrera por un asiento: 1 gana, el otro `CONFLICTO`; reconexión a la otra instancia en ~1–3 s |
| 3 | Acceso desde la red local | Diagnóstico, reglas de firewall con UAC real (creadas y quitadas), cliente por la IP de la red |
| 4 | Documentación, OpenAPI y versión 0.5.0 | 48 unitarias + 44 *IT, 4 del worker y 18 del cliente; `docker compose build`; Swagger por Nginx; aviso en vivo con `probar-sockets.ps1` |

## v0.4.0 — sistema distribuido (27 de noviembre de 2026)

Entorno: PC de pruebas (Windows, 8 hilos, 8 GB RAM), Docker Desktop (Engine 29.9.3, VM WSL2 de
3.7 GB), Oracle JDK 24.0.1 en el host (compila con release 17) y Temurin 17.0.21 en los
contenedores. Cada etapa terminó con pruebas en verde y un commit (ver `git log`).

| Etapa | Qué se verificó | Resultado |
|---|---|---|
| 0 | Línea base en Windows (`.bat`) | 33/33 pruebas, 1/99, laboratorio 6/6 |
| 1 | Puntos de cambio sin cambiar comportamiento | 33/33 sin editar pruebas |
| 2 | Esquema y carga del catálogo | 504 viajes, 18,144 asientos; dos cargas y dos migraciones simultáneas sin duplicar |
| 3 | `InventarioPostgres` | 8 escenarios de memoria contra PostgreSQL; 100 hilos en dos pools: 1/99; base caída → 503 |
| 4 | Opiniones en PostgreSQL | 100 opiniones concurrentes desde dos instancias: 100 votos |
| 5 | Dos instancias detrás de Nginx | 1/99 por Nginx (50 y 50 por instancia); failover `stop`: 0 fallas; `kill`: 11 fallas en ~140 ms; 0 duplicados |
| 6 | Rendimiento 1 vs 2 instancias | 42 corridas, 0 errores, 0 duplicados (ver `docs/informe/`) |
| 7 | Outbox | Venta y evento juntos; fallo forzado no deja ni venta sin evento ni evento sin venta |
| 8 | Publicador a RabbitMQ | 20 ventas con RabbitMQ caído (201/200); los eventos salieron al volver |
| 9 | Worker idempotente | Duplicado → 1 notificación; inválido → DLQ; worker caído → procesa lo acumulado |

Pruebas automáticas: 33 sin Docker y 40 `*IT` en bus-reservas; 4 `*IT` en notificaciones-worker.

**Mejoras de interfaz (después de la v0.4.0).** Lista de salidas con asientos libres y orden en ambos
sentidos, comprobante imprimible, temas Claro/Oscuro/Alto contraste y estado real en "Mi reserva".
Solo cambian archivos de `static/`; la API y la lógica de concurrencia no se tocaron. Revisadas en el
navegador en los tres temas, en escritorio y móvil, incluida la hoja de impresión; las 33 pruebas,
las 40 `*IT` y las 4 del worker siguen pasando. Capturas en `docs/capturas/`.

### Verificación final desde cero

27 de noviembre de 2026, con el commit `bf97312`. Se ejecutó `docker compose down -v`
(volúmenes borrados) y luego `build` y `up -d --wait`: los 6 servicios quedaron `healthy` en 70 s.

| Paso | Resultado |
|---|---|
| Arranque sobre volúmenes vacíos | `01-bases.sh` creó la base del worker; una instancia aplicó V1-V3 y la otra las encontró al día; 504 viajes y 18,144 asientos |
| `prueba-e2e.ps1 -Estricto` (1.ª) | Todo OK: 1/99 por Nginx (50 y 50), 10 ventas → 10 eventos → 10 notificaciones, evento repetido con `entregas=2` y 1 notificación |
| `prueba-failover.ps1 -Modo kill` | 10,892 solicitudes; 13 fallas (11 respuestas 502 y 2 sin respuesta) en unos 150 ms; 0 duplicados; `reservas-1` volvió a la rotación |
| `prueba-rabbit-caido.ps1` | 20 ventas 201/200 con RabbitMQ detenido; 20 eventos pendientes; publicados 31 s después de iniciarlo |
| Worker detenido | 5 ventas 201/200; 5 mensajes en cola; procesados 25 s después de iniciarlo |
| `prueba-e2e.ps1 -Estricto` (final) | Todo OK. **45 ventas confirmadas = 45 eventos = 45 notificaciones**; 0 duplicados; 0 pendientes; DLQ vacía |
| `PRUEBAS_LABORATORIO.bat` por Nginx | 6/6 |

Evidencias: `evidencias/e2e-20261127-123207.txt`, `e2e-20261127-123529.txt`,
`failover-20261127-123258.*` y `laboratorio-20261127-123532-429.json`.

Matriz oficial de rendimiento sobre esta versión (`rendimiento/resultados/20261127-143523/`,
37 min, plan Equilibrado, PC conectada a la corriente): 42 corridas, 0 errores, 0 retenciones
huérfanas, 0 duplicados y 0 eventos pendientes al terminar. Escenario A: 1.01× a 1.19× con dos
instancias (cuello de botella en PostgreSQL, hasta 97 % de su CPU). Escenario B: 7.2 → 14.8
confirmaciones/s (2.06×). Análisis en `docs/informe/analisis-rendimiento.md`.

---

## v0.3.0 — monolito en memoria

Fecha de la entrega: 19 de octubre de 2026.
Entorno: Linux, OpenJDK 17.0.20, Maven 3.9.11 y Spring Boot 3.5.16.
Servidor de verificación: 127.0.0.1:18083; el paquete conserva 8080 por defecto.

## Pruebas automatizadas

Maven verify: 33 pruebas, cero fallos, cero errores y cero omitidas.
- InventarioEnMemoriaTest: 8.
- CatalogoYOpinionesTest: 6.
- ApiIntegracionTest: 10.
- LaboratorioTest: 9.

Se validaron exclusividad del asiento, vencimiento, cancelación y confirmación,
catálogo y opiniones concurrentes, API, seis demostraciones, orden de fases,
cierre y repetición del deadlock, interrupción y recuperación de trabajadores,
rechazo de experimentos simultáneos y separación del inventario de viajeros.

Los resultados de Maven están en evidencias/pruebas-maven-v3.txt.

## Ejecutable y procesos separados

El JAR se inició como proceso Java. ClienteLaboratorio.java ejecutó las seis
rutas HTTP y guardó sus respuestas completas. Todas devolvieron correcto=true.
Los valores observados fueron:

- reservas: {"conflictosProtegida": 1, "compradores": 2, "aceptadasVulnerable": 2, "aceptadasProtegida": 1, "intercaladoForzado": true}
- deadlock: {"hilosEnCiclo": 2, "deadlockDetectado": true, "operacionesCorregidas": 2, "hilosLiberados": true, "limiteEsperaMs": 1000}
- pool: {"picoConcurrente": 3, "aceleracionObservada": 2.97, "demoraPorTareaMs": 60, "concurrenteMs": 243.25, "secuencialMs": 722.41, "trabajadores": 3, "tareasPorModo": 12}
- semaforo: {"permisos": 3, "permisosAlFinal": 3, "atendidos": 10, "clientes": 10, "picoActivo": 3}
- embarque: {"pasajeros": 3, "validaciones": 9, "etapas": 3, "barrerasAbiertas": 3}
- cola: {"pendientesAlFinal": 0, "sinDuplicados": true, "picoColaObservado": 3, "solicitudes": 12, "procesadas": 12, "capacidad": 3, "consumidores": 2}

El cliente de carga envió 100 solicitudes reales con 16 trabajadores al asiento
20 de LIM-ICA-01, inicialmente libre:
- Retenciones creadas (201): 1.
- Conflictos (409): 99.
- Otros errores: 0.
- Tiempo del lote: 86.59 ms en esta ejecución.
- La retención creada se canceló y se comprobó que el asiento volvió a disponible.

Estos tiempos son locales; no prometen un rendimiento en otros equipos.
Las respuestas por segundo incluyen conflictos, no solo reservas exitosas.
Los archivos completos con fecha están en evidencias.

## Interfaz

Interacciones DOM con JSDOM y el JAR real por HTTP:
- Seis botones del laboratorio, ejecución individual y conjunta, métricas,
  tabla de eventos, historial y referencias de código.
- Comparación visual de tiempos basada en las métricas recibidas.
- Exportación JSON con siete ejecuciones de la sesión y limpieza del historial.
- Botones bloqueados durante la ejecución y recuperación ante HTTP 429.
- Ocho destinos, tres empresas, cambio de recorrido y filtros por servicio.
- Capacidades de 24, 36 y 48 asientos, retención y confirmación.
- Cambio de fecha, publicación y edición de opinión sin duplicar votos.
- Comentarios tratados como texto, sin insertar HTML ejecutable.
- Cero errores JavaScript en estas interacciones.

El detalle está en evidencias/interfaz-v3.json. Node/JSDOM solo se utilizaron
como herramientas de verificación; no se necesitan para ejecutar el proyecto.

## Verificación en Windows (27 de noviembre de 2026)

Entorno: PC de pruebas con Windows, Oracle JDK 24.0.1 (compila con release 17),
Maven Wrapper y Spring Boot 3.5.16. Es la primera ejecución en Windows.

Problema encontrado: con la ruta temporal del perfil (C:\Users\NOMBRE APELLIDO\...),
java.nio no pudo crear su socket Unix interno ("Unable to establish loopback
connection"). Ocurría con JDK 22 y 24, dentro y fuera de cualquier entorno aislado.
Por eso Tomcat no arrancaba (INICIAR.bat fallaba) y las 10 pruebas de
ApiIntegracionTest daban error; las otras 23 pasaban.

Corrección, sin cambiar código Java ni pruebas:

- pom.xml: perfil windows-socket-temporal, activo solo en Windows, que agrega
  -Djdk.net.unixdomain.tmpdir=%PUBLIC% a la JVM de las pruebas.
- INICIAR.bat, PRUEBA_CONCURRENCIA.bat y PRUEBAS_LABORATORIO.bat pasan la misma opción.
- COMPILAR.bat llama a "%~dp0mvnw.cmd" para no depender de la carpeta actual.

Resultados después de la corrección, ejecutando los .bat sin opciones manuales:

- COMPILAR.bat: 33 pruebas, cero fallos y cero errores.
  Evidencia: evidencias/pruebas-maven-windows-20261127.txt.
- INICIAR.bat: el servidor responde en /hola con la versión 0.3.0.
- PRUEBA_CONCURRENCIA.bat: 1 respuesta 201, 99 respuestas 409, 0 otros errores.
  Latencia p95 de 134.64 ms. Evidencia: evidencias/concurrencia-20261127-095447-850.txt.
- PRUEBAS_LABORATORIO.bat: 6/6 demostraciones con el resultado esperado.
  Evidencia: evidencias/laboratorio-20261127-095451-284.json.

## Límites de la verificación

JSDOM comprueba comportamiento del DOM, no renderizado visual ni tamaños reales
de pantalla. No se ejecutó un navegador gráfico para esta entrega.
No se ejecutaron NetBeans ni una prueba desde otra PC de la LAN. Los .bat de
Windows se verificaron el 27 de noviembre de 2026 (sección anterior).
Los clientes Java sí se ejecutaron como procesos independientes.

La versión sigue sin base de datos, autenticación, cobros reales ni mensajería
distribuida. No acredita por sí sola la evaluación final de la semana 16.
