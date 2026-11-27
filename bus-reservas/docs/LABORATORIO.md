# Guía de lectura y sustentación — v0.3.0

## Qué presentar primero

Problema: varios compradores pueden intentar reservar el mismo asiento de un
mismo viaje. La aplicación debe aceptar una sola retención vigente y atender
otras solicitudes sin bloquear innecesariamente todo el inventario.

En el portal, muestra selección, retención y confirmación. Después abre
http://127.0.0.1:8080/laboratorio.html para explicar los conceptos.
La información técnica permanece fuera de la experiencia de compra.

Todos los archivos Java del laboratorio están en
src/main/java/pe/edu/reservas/laboratorio.
En NetBeans aparecen en Source Packages → pe.edu.reservas.laboratorio.
Las pruebas están en Test Packages. tools/ contiene clientes independientes;
se localizan también desde la pestaña Files/Archivos.

## 1. Condición de carrera: dos compradores

Archivo: LaboratorioReservas.java.
Buscar: AsientoVulnerable, vulnerable, protegida.
Código real protegido: infraestructura/InventarioEnMemoria.java → retener.

La variante vulnerable separa leer libre y asignar comprador. Una barrera hace
que ambos hilos completen la lectura antes de escribir. Así el error es
reproducible y no depende de ejecutar muchas veces hasta tener suerte.

La variable volatile hace visible el valor, pero no vuelve atómica toda la
regla. El contador de aceptaciones es atómico para medir correctamente el error;
no protege la disponibilidad del asiento.

Resultado esperado: dos aceptaciones incorrectas en la variante vulnerable.
Después se crea un InventarioEnMemoria propio del experimento. Su método
retener comparte un lock por asiento: una solicitud obtiene la retención y
la otra recibe conflicto.

El inventario de la página no se usa. Una barrera dentro de la sección crítica
del asiento sería una mala solución: el primer hilo podría esperar al segundo
mientras el segundo no logra adquirir ese mismo lock.

Pregunta para defender: ¿por qué no basta con ConcurrentHashMap?
Respuesta: protege sus operaciones, pero comprobar disponibilidad y registrar
una reserva siguen siendo una operación compuesta que debe coordinarse.

## 2. Deadlock: asiento y pago

Archivo: LaboratorioDeadlock.java.
Buscar: bloquear, findDeadlockedThreads, ordenada.

Dos locks de prueba representan asiento y pago.
A posee asiento y espera pago. B posee pago y espera asiento.
Una barrera coordina que ambos posean el primero antes de solicitar el segundo.

ThreadMXBean.findDeadlockedThreads detecta un ciclo real de espera por
sincronizadores de la JVM. Se muestran nombres de hilos y propietarios de locks.
No se utiliza una bandera inventada para afirmar que hubo deadlock.

Para recuperar el experimento se interrumpen los trabajadores y se espera su
terminación. lockInterruptibly permite salir de la espera; finally libera los
locks adquiridos. Esto es limpieza de la demostración, no una propiedad que
resuelva automáticamente cualquier deadlock de cualquier programa.

En la versión corregida ambos trabajadores adquieren asiento y después pago.
tryLock(1, TimeUnit.SECONDS) acota cada espera. Mantener un orden común elimina
el ciclo de este ejemplo; el timeout permite abortar una adquisición que tarde.

Resultado esperado: deadlockDetectado=true, hilosEnCiclo=2, hilosLiberados=true
y operacionesCorregidas=2. La prueba automatizada comprueba también que no quedan
trabajadores vivos y que el servidor puede seguir reservando.

Pregunta para defender: ¿por qué esperar un lock no siempre es deadlock?
Respuesta: hay deadlock cuando existe una espera circular que impide avanzar;
la espera normal por una operación breve puede terminar cuando su dueño libere.

## 3. Procesamiento concurrente y comparación de tiempos

Archivo: LaboratorioPool.java.
Pool compartido por las tareas: Trabajadores.java → newFixedThreadPool.
Cliente HTTP adicional: tools/ClienteConcurrente.java.

Se ejecutan las mismas doce tareas independientes:
primero una detrás de otra y después con tres trabajadores.
Cada tarea incluye 60 ms de espera artificial, como una operación de I/O simulada,
y devuelve el mismo resultado calculado en ambos modos.

Future permite recuperar resultados y detectar excepciones.
El tiempo del pool incluye crearlo, ejecutar, recoger resultados y cerrarlo.
La relación de tiempos observada se calcula como tiempo secuencial / tiempo con pool.

No se promete una aceleración fija. Es una sola medición local con espera
simulada, no un benchmark estadístico de CPU ni una medida de ventas por segundo.
La prueba verifica el resultado y la cantidad de tareas; no exige que el equipo
alcance un tiempo prefijado.

El cliente de carga real envía 100 solicitudes con 16 trabajadores; Tomcat utiliza
su propio pool, configurado hasta 20 hilos HTTP. Solicitudes, trabajadores cliente
y trabajadores servidor no son la misma cantidad.

## 4. Semáforo: diez clientes y tres puestos

Archivo: LaboratorioSemaforo.java.
Buscar: Semaphore(3, true), tryAcquire, release.
En el portal: aplicacion/ServicioReservas.java → conPermiso.

Diez clientes coordinan el inicio mediante CountDownLatch y compiten por tres
permisos. Solo se cuenta una atención activa después de obtener el permiso.
Al terminar, incluso ante una interrupción, se devuelve el permiso adquirido.

Resultado esperado: atendidos=10, picoActivo<=3 y permisosAlFinal=3.
Que haya diez hilos cliente no autoriza diez atenciones simultáneas.

El semáforo limita capacidad; el lock del inventario protege la exclusividad
de un asiento. Los dos mecanismos cumplen responsabilidades diferentes.

## 5. Barreras: embarque por etapas

Archivo: LaboratorioEmbarque.java.
Buscar: CyclicBarrier(3, ...), barrera.await.

La simulación agrupa a Ana, Luis y Carla en un lote.
Cada pasajero realiza identificación, validación de reserva y asignación de asiento.
La fase siguiente se abre solo cuando los tres completaron la anterior.

La acción de barrera registra BARRERA_ABIERTA. En la tabla deben aparecer tres
FIN_ETAPA antes de esa apertura y ningún INICIO_ETAPA de la siguiente fase antes
de ella. La misma barrera se reutiliza tres veces.

Resultado esperado: nueve validaciones, tres aperturas.
La asignación se simula en el laboratorio; no retiene asientos del portal.

La prueba con barrera entre confirmar y cancelar se conserva en
InventarioEnMemoriaTest. Aquella prueba de competencia y este flujo por etapas
son escenarios diferentes; ahora se pueden explicar ambos.

## 6. Productor-Consumidor y cola limitada

Archivo: LaboratorioCola.java.
Buscar: ArrayBlockingQueue, put, take.

Un productor crea doce trabajos y dos consumidores los procesan.
La cola tiene capacidad tres. put espera si no hay espacio; take espera si no
hay trabajo. No se usa un bucle de sondeo para consumir.

Se controla el primer llenado para hacer visible el tamaño del búfer.
Dos señales de fin, una por consumidor, permiten terminar los trabajadores.
El estado de la cola puede cambiar entre observación y siguiente instrucción;
COLA_LLENA registra la observación y no afirma que una espera durara un tiempo fijo.

Resultado esperado: doce trabajos distintos procesados, cero pendientes y un
máximo observado de tres en cola.
Es una cola en memoria dentro de la JVM, no RabbitMQ ni una cola durable.
Este ejemplo no demuestra entrega única ante reinicios o fallos de red.

## Hilos, procesos, latches y contadores

- El servidor es un proceso Java; navegador y clientes Java son otros procesos.
- CountDownLatch coordina inicio o espera un conjunto de tareas; su contador
  no se reinicia. CyclicBarrier se reutiliza al completar un grupo.
- AtomicInteger, AtomicLong y LongAdder permiten actualizar contadores desde
  varios hilos. Un conjunto de contadores leído por separado no es una
  instantánea global atómica.
- Trabajadores crea un pool por experimento y lo cierra. La aplicación real
  utiliza el pool administrado por Tomcat.
- Cada respuesta del laboratorio tiene un UUID y una fecha de ejecución.
- Solo puede ejecutarse un experimento a la vez por proceso servidor. Eso
  controla carga; no bloquea las reservas normales.

## Orden recomendado de demostración en clase

1. Arrancar v0.3.0 y comprobar /hola.
2. Mostrar el portal y explicar el recurso compartido: viaje + asiento.
3. Ejecutar las seis tarjetas, leyendo resultado, métricas y eventos.
4. Abrir el archivo y método que indica cada resultado.
5. Descargar el JSON o ejecutar PRUEBAS_LABORATORIO.bat.
6. Ejecutar PRUEBA_CONCURRENCIA.bat para competir contra el inventario del servidor.
7. Conservar el archivo generado y capturas del propio equipo para el informe.

## Qué queda fuera

La tercera versión no implementa modelo actor, livelock, Exchanger, persistencia
en BD, mensajería distribuida, pagos reales o balanceo entre varios servidores.
La comparación secuencial/pool usa tareas independientes con espera simulada;
no presenta la serialización de un mismo asiento como un error de rendimiento.

Las pruebas de LAN y la documentación formal final se deben completar con las
evidencias del equipo y las pautas vigentes del docente.

## Referencias técnicas

- Java 17 ReentrantLock:
  https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html
- Java 17 ThreadMXBean:
  https://docs.oracle.com/en/java/javase/17/docs/api/java.management/java/lang/management/ThreadMXBean.html
- Java 17 CyclicBarrier:
  https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/concurrent/CyclicBarrier.html
- Java 17 CountDownLatch:
  https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/concurrent/CountDownLatch.html
- Java 17 BlockingQueue:
  https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/concurrent/BlockingQueue.html
