# Verificación v0.3.0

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

## Límites de la verificación

JSDOM comprueba comportamiento del DOM, no renderizado visual ni tamaños reales
de pantalla. No se ejecutó un navegador gráfico para esta entrega.
No se ejecutaron NetBeans, Windows .bat ni una prueba desde otra PC de la LAN
en este entorno. Sus instrucciones están incluidas para verificarlas en el equipo
del estudiante. Los clientes Java sí se ejecutaron como procesos independientes.

La versión sigue sin base de datos, autenticación, cobros reales ni mensajería
distribuida. No acredita por sí sola la evaluación final de la semana 16.
