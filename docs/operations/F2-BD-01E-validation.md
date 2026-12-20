# F2-BD-01E: validación sintética controlada

**Estado vigente:** COMPLETADO Y VALIDADO. VALIDACIÓN E CONFORME — SOLO SINTÉTICA. Se acreditaron los 12 criterios de aceptación y se conciliaron E01–E09 y E-V12. Véase §56.

## Baseline y frontera

- `develop` limpio al inicio en `4cfd3cd902f31a3c4e3fe5af0f28719090dfdf6e` (commit D.5 local, sin push), descendiente de B, C, D.1 y D.4. El diff D.4..D.5 contiene solo tests/recursos, scripts y documentación.
- V1–V17 coinciden con B y V18 con C; SHA-256 de V18: `200786eeb38e806512475eb9bbd20d04b1ab9ab1d40b8fda9886301587c3d565`.
- Java 21.0.12.1, Maven Wrapper 3.9.16, Spring Boot 3.2.12, Flyway 9.22.3, PostgreSQL JDBC 42.6.2 y Testcontainers 1.21.4. Docker Desktop local `desktop-linux`/Engine 29.7.2, imagen local `postgres:16` con ID `sha256:f1c3376c26f2609ab9f29f71f824103fe2fcd8ee0346485cb6122a4f93df6f94`. Docker rechazó la publicación en 55432 pese a no tener listener/exclusión; el puerto 55433 sí pasó prueba real de publicación temporal en `127.0.0.1` y petición HTTP. El nuevo scope fija 55433.
- La selección test usa perfil `test`, proveedores IA y cliente de preprocesamiento mock, Flyway y SQL init runtime desactivados, Hibernate `validate`. No se observó ninguna variable heredada `DB_*`, `SPRING_*`, Docker/Testcontainers, JVM/Maven o E. Ejecutar Maven/Docker con la cuenta local HP y entorno aislado; la cuenta sandbox carece de acceso ordinario a Docker y al Wrapper. No usar contexto remoto ni conexiones institucionales.

## Broker de plataforma de pruebas

`scripts/e-broker-core.psm1` valida el alcance, observaciones, pruebas independientes y documentos D.4. `scripts/e-broker.ps1` emite un par individual después de observar el contenedor propio con Docker y consultar PostgreSQL local mediante `docker exec` de lectura. Verifica imagen, puerto publicado solo en 127.0.0.1, dirección de puente, certificado efímero autofirmado con SAN localhost/127.0.0.1, TLS, rol, OID, history, tablas vacías antes del bootstrap, seis tablas institucionales y ausencia de operación antes de abrir. El harness sigue usando JDBC `sslmode=verify-full` y su CA efímera. El broker no concede `CONNECT`; D.4 lo hace tras la autorización `open` individual.

Cada emisión escribe documento, secreto ADMIN sintético (solo `manifest`), recibo y al final el SHA-256 individual. Un archivo previo, parcial, duplicado o una discrepancia interrumpe la corrida; no se reintenta el mismo destino. El recibo de rechazo conserva solo una razón redactada. El scope declara el fixture ficticio, los hashes de fuentes, commit, imagen, roles, escenario exacto, cuota y vencimiento; sus bytes y el identificador de aprobación se entregan por un canal externo distinto. El hash que imprime el generador del borrador **no** es aprobación. No ejecutar el supervisor usando el digest del borrador sin aceptación explícita del responsable.

El inventario fijado desde el código es de **152 escenarios V18 completos y 10 V17 E02**, 466 pares documento/digest y hasta 152 secretos ADMIN. Las 17 integraciones adaptadas aportan 150 destinos V18; `EProvisioningContractIT` y `EMainGateIT` aportan dos. AUDIO expande 11+7 parámetros y PDF tres. `application`, `user_listing` y `standard_session` comparten una base por clase. Los diez nombres E02 se corresponden con los diez métodos de `EPreV18GuardIT`. Un cambio de invocaciones exige nuevo inventario y sobre.

### Pruebas puras realizadas

```powershell
.\scripts\e-broker-core.tests.ps1
```

Resultado vigente: **46 decisiones pasaron** y los siete scripts nuevos parsearon sin error. Incluyen V18/V17 positivos simulados; rechazo de alcance/digest/formato/expiración, imagen, rol, endpoint, escenario, fase, OID, falta de prueba independiente, datos previos, cuota, duplicado, replay, ruta dentro del repositorio, publicación parcial y forma ambigua de `docker inspect`. El proceso de prueba no abrió Docker/DB ni emitió aprobaciones utilizables. La comprobación dinámica del observador Docker/SQL queda para un nuevo escenario autorizado.

El primer intento aprobado se detuvo en la observación target inicial por un defecto del broker al interpretar un array JSON unitario de `docker inspect`. El segundo se detuvo también antes de target: la IP de puente de Docker carecía del sufijo `/32` que produce `inet_server_addr()::text`. En ambos casos no se emitió documento/digest ni se creó base. Se corrigieron los dos contratos y se fijó la regresión pura.

El tercer intento, aprobado con ID `E01E-8e5ee8f31cf2470db5d1`, emitió un `target` individual para `admission_http_1`. La dirección real observada y aprobada fue `172.17.0.3/32`, con documento y digest coincidentes. `ProvisioningTarget` de D.4 acepta una IP sin máscara, mientras `DbIdentity.read()` obtiene `inet_server_addr()::text` con `/32`; la deserialización falló antes de crear los roles migrador/runtime o la base del escenario. El supervisor detuvo Maven y broker, no hubo manifest, bootstrap, open ni secreto ADMIN. El contenedor exacto fue retirado por Testcontainers. Es un defecto del contrato productivo, fuera de las correcciones permitidas dentro de E. El informe E conserva el detalle y la propuesta separada. Las raíces y sobres fallidos no se reutilizan.

## Alcance consumido y continuidad

El tercer y cuarto sobres fueron aprobados expresamente, usados una vez y consumidos por los fallos descritos. Sus SHA, vigencias, fixture y raíces privadas están en el informe ignorado de E. La ruta del scope y el fixture son externos al repositorio. Las raíces `approvals`, `digests`, `secrets`, `receipts` y `evidence` permanecen como evidencia privada; no se reutilizan.

La continuación de E requiere resolver el defecto D.4 mediante una decisión y cambio separados, revisar sus guardas y preparar un nuevo sobre/raíces/autorización. Las cinco clases históricas V13/V16/V10/V17/V17 requieren además un alcance separado y targets propios. La política de delegación E_ISOLATED no autoriza por sí sola un nuevo sobre.

## Procedimiento para una futura corrida, tras corrección y nuevo sobre aprobado

1. Verificar Docker local, imagen, puerto, alcance, vigencia, hashes y custodia nueva. Ejecutar `test-compile` offline y la regresión pura acumulativa de 42 clases indicada en la especificación. Guardar el log y los XML nuevos. Si falla la regresión, resolverla antes de solicitar un alcance dinámico.
2. Ejecutar **solo con un nuevo SHA/ID aprobado expresamente** desde la raíz del repositorio, con la cuenta local que tiene acceso a Docker/Maven y PowerShell 7.5 o posterior:

   ```powershell
   .\scripts\e-run-supervisor.ps1 -ScopePath '<scope-externo-aprobado>' -ApprovedScopeSha256 '<sha256-aprobado-del-scope>' -ApprovalId '<id-aprobacion>' -FixturePath '<fixture-externo-aprobado>'
   ```

   El supervisor decide el selector desde el propósito aprobado. `E_INCREMENTAL` ejecuta exclusivamente los tres métodos de §38. `E_GROUPED` ejecuta el selector de pendientes de §48 vinculado al sobre aprobado. `E_INTEGRAL` ejecuta las 21 clases en serie. El listener detiene nuevos destinos ante fallo crítico o desconocido; el supervisor detiene la emisión al recibir la señal crítica, al fallar el broker o al vencer el alcance. Los fallos funcionales clasificados quedan en Surefire y llegan a reconciliación. No usar Maven global, LiveIT, CI ni backend fuera del main controlado de E05.
3. Conciliar cada recibo, escenario y fase con observación y XML fresco. Registrar éxitos, fallos funcionales, eventos críticos, bloqueados sin inicio y archivado incompleto. Retirar solo el contenedor propio identificado y preservar logs en custodia privada. Un fallo funcional clasificado solo permite continuar si consta el cierre seguro y el destino siguiente está en el inventario. Nunca reutilizar destinos ni autorizaciones.
4. Los cinco históricos requieren un alcance independiente y siguen fuera de esta replanificación autorizada. Su evidencia permanece como requisito separado de E-V11.

## Evidencia y cierre

La [matriz D.5](F2-BD-01D5-test-matrix.md) define los métodos E01–E09. Conservar por requisito cadena Flyway, firma 19/290/147/22/2, seis GUC, snapshots de rollback, bootstrap, ACL/CONNECT, gate/main, escritores, cuatro modalidades, HTTP, concurrencia, retención y cinco históricos. Derivar totales de XML Surefire nuevos con método/parámetros, fallos/errores/skips/aborted y código de salida. Registrar en el informe ignorado `codex-prompts/F2/F2-BD-01E/IDENTIPAT_IA_INFORME_IMPLEMENTACION_F2_BD_01E_v1.0.md`. Sin 12/12 criterios probados, el estado sigue BLOQUEADO o PARCIAL, nunca «VALIDACIÓN E CONFORME».

## Diagnóstico del bloqueo PostgreSQL de V18

El cuarto piloto resolvió target; la corrección de `ProvisioningTarget` quedó compilada y probada por **198 pruebas puras**. Luego Flyway llegó al inicio de V18 y quedó bloqueado: PID 198 (`d5_migrator`) permanecía `idle in transaction`, retenía `AccessShareLock` sobre `public.flyway_schema_history` y su última consulta observada era `SELECT COUNT(*) FROM pg_namespace WHERE nspname=$1`. PID 199 ejecutaba V18 y esperaba `AccessExclusiveLock`; `pg_blocking_pids(199)` identificó al 198. Se paró la corrida; no hubo manifest/bootstrap/open. El detalle se conserva en el informe acumulativo §14.

La causa técnica más probable es Flyway 9.22.3 usando su advisory lock PostgreSQL **transaccional** predeterminado en la conexión interna de coordinación, mientras la migración corre por otra conexión y V18 intenta bloquear su history. La atribución del PID a esa conexión de coordinación es inferida por consulta/patrón, no se confirmó con `application_name` o instrumentación de conexiones. `ProvisioningRunner` mantiene una conexión externa abierta durante `info/migrate/validate`; `BoundFlywayDataSource` requiere autocommit, valida identidad/GUC y no abre explícitamente la transacción observada. No se identificó una transacción del harness que explique directamente el PID blocker.

Flyway documenta que `postgresql.transactional.lock=false` cambia a locks advisory de sesión; la opción existe en Flyway 9.x y está presente en el artefacto local 9.22.3. Programáticamente se puede aplicar a `FluentConfiguration` mediante `.configuration(Map.of("flyway.postgresql.transactional.lock", "false"))`, o por `PostgreSQLConfigurationExtension.setTransactionalLock(false)`. El lock de sesión debe mantener la serialización; la atomicidad de V18 debe permanecer activa por separado. No se ha aplicado la opción ni cambiado `executeInTransaction`, locks SQL, history o V18.

Propuesta: antes de otra corrida integral, preparar un piloto mínimo con scope y destino nuevos aprobados. Configurar coherentemente el Flyway productivo y los constructores Flyway del harness; comprobar exclusión con dos migradores, tipo/ciclo de vida del lock, liberación en éxito/error, autocommit e identidad/GUC, rollback transaccional de V18 y ausencia de transacción idle bloqueando history. El sobre del cuarto intento quedó consumido. No ejecutar nada con ese scope/destino.

### Contrato del piloto de locks autorizado para preparación

El piloto tendrá exactamente cuatro identidades de escenario y cuatro bases nuevas como máximo: `pilot_p01` reproduce el bloqueo predeterminado con timeout y captura de `pg_stat_activity`, `pg_locks` y `pg_blocking_pids`; `pilot_p02` usa `postgresql.transactional.lock=false` para V1–V18; `pilot_p03` verifica exclusión de dos migradores sobre un mismo historial; `pilot_p04` verifica rollback y liberación del lock ante un fallo controlado. Cada destino requiere target individual, observación independiente, TLS `verify-full`, roles separados, OID y GUC ligados por conexión. P01 termina al confirmar la espera, sin reintento en la misma base. Los cuatro escenarios son independientes y no pertenecen a la cuota E01–E09.

El scope del piloto deberá declarar `purpose=FLYWAY_LOCK_PILOT`, el inventario exacto de cuatro escenarios, selector exclusivo, máximo cuatro targets, plazo finito, hashes de código de instrumentación/runner, configuración Flyway evaluada, V18 y herramientas del broker. El supervisor de E integral debe rechazar ese propósito, y el runner del piloto debe rechazar cualquier scope integral. Las pruebas puras deben demostrar esa separación antes de generar un SHA para aprobación. La autorización previa de la corrida de 162 escenarios no autoriza el piloto.

**Implementado; sobre presentado y luego aprobado:** el propósito `FLYWAY_LOCK_PILOT` limita el broker a `pilot_p01`–`pilot_p04`, cuatro target individuales y los modos `transactional/session/session/session`; el supervisor selecciona solo `e-maven-lock-pilot.ps1` y verifica hashes de runner, prueba e instrumentación. `FlywayLockPilotIT` intenta los destinos nuevos P01–P04 y registra PID/`application_name` tras conectar. P01 fija `lock_timeout=3s`; el supervisor fija deadline global de 35 minutos. Se conservaron las comprobaciones independientes de Docker/TLS, roles, identidad, OID y GUC. La batería pura del broker terminó 54/54; Maven compiló y la regresión pura D.5 vigente terminó 198/198. El resultado dinámico del sobre aprobado se documenta en §16.

El sobre `E01E-c94ffa04836b4dabb1c4` fue aprobado, ejecutado una vez y consumido. Su SHA, inventario, vigencia, raíces y resultado están asentados en §16; no reutilizarlo como autorización.

## 16. Ejecución autorizada del piloto FLYWAY_LOCK_PILOT

El responsable aprobó exactamente el scope `E01E-c94ffa04836b4dabb1c4`, SHA-256 `39466ed5b1b4314140341ee8e3bdc49aee4ecec221333a1aea197d84c0846556`. La ejecución ocurrió dentro de la vigencia del scope. El preflight confirmó el SHA, commit, V18, runner, broker, test e instrumentación; Docker `desktop-linux`, imagen PostgreSQL 16, ausencia de overrides y puerto TCP libre en 55432. El fixture se regeneró en la custodia privada y su hash coincidió con el alcance. El inventario de approvals/digests era exactamente P01–P04.

El supervisor lanzó únicamente `FlywayLockPilotIT`. Surefire registró cuatro tests, cero failures, cuatro errors, cero skipped, salida 1. P01, P02, P03 y P04 fallaron al iniciar Testcontainers: Docker Desktop devolvió `ports are not available ... 127.0.0.1:55432 ... bind ... Only one usage of each socket address`. El fallo ocurrió en `EIsolatedDatabase.stageV17()` al arrancar PostgreSQL, antes de establecer una conexión con la base o emitir observaciones target. La comprobación previa no encontró listener, y `netsh` no mostró 55432 en los rangos TCP excluidos IPv4/IPv6; después no quedó ningún contenedor del piloto publicado en ese puerto. Por tanto, la causa operativa inmediata está confirmada como rechazo de bind de Docker Desktop, pero su origen en la capa host/Docker no quedó identificado.

No se creó base ni target/recibo; no se ejecutaron V1–V18 en este intento, P01 no reprodujo el lock original, P02 no probó migración con lock de sesión, P03 no probó exclusión concurrente y P04 no probó rollback/liberación. No se generó `connections.private.jsonl`, pues no hubo conexiones JDBC. La guarda de `skipAfterFailureCount=1` no impidió que Surefire intentara los cuatro métodos después del primer error de arranque; debe corregirse antes de un nuevo alcance dinámico. Se conserva el XML, salida privada Maven y resumen no sensible de resultados bajo la raíz privada del scope. SHA-256: XML Surefire `31293ef4fa560babb3c522300f1a1759f5eb03adaec7a4665ab0526402469969`; salida Maven `ac8e8212721ec78c7ee3d75431e7faa01ae4bb21069fde2f0caddcaf7a066130`; resumen privado `8e9dd83873b7b2e0c8949f7b5ef6ba548310cebeb28f4af8dccae503c646ff52`.

El sobre queda consumido y no se reintentará. No se modificaron V1–V18, la configuración productiva de Flyway, historial, TLS, roles ni guardas D.4; tampoco se ejecutó la suite integral E, ni se hizo commit/push o avance a F. El piloto es **no concluyente/bloqueado por el entorno**. Cualquier nueva ejecución requiere corregir el control fail-fast, identificar y resolver el bind de Docker dentro de un nuevo inventario/puerto autorizado, crear raíces y destinos nuevos, y obtener aprobación expresa del nuevo scope.

## 17. Correcciones operativas y nuevo scope exclusivo

**Puerto Docker.** La inspección de solo lectura confirmó Docker Desktop `desktop-linux`, Linux Engine 29.7.2. En Windows no había listeners en 55432 ni en los candidatos próximos; 55432 tampoco aparece en los rangos excluidos IPv4/IPv6 ni en `portproxy`. El intento anterior de Testcontainers en 55432 falló al hacer bind. Con autorización específica del responsable se creó un único contenedor temporal `python:3.12-slim` local (ID de imagen `sha256:78387bc3881b8273120a12ebe6c1ab22b018ccc2c9adf565ae1ac9b536e184ea`), sin PostgreSQL ni volúmenes, solicitado con publicación `127.0.0.1:55433:8080`. El servidor HTTP local respondió 200 en `127.0.0.1:55433`. Un error en el parseo PowerShell de la forma unitaria de `docker inspect` ocurrió después de las aserciones de bind/HTTP; el `finally` detuvo el contenedor exacto y una consulta posterior confirmó cero contenedores y cero listeners (solo conexiones TCP transitorias `TIME_WAIT`). Se elige 55433. Evidencia privada `evidence/port-bind-diagnostic.json`, SHA-256 `c0e703f49cd4358ae9edb16514a19255bbfc5de0de8c0a3e1871f4160b217047`. No queda contenedor diagnóstico ejecutándose.

**Fail-fast.** `e-maven-lock-pilot.ps1` ahora acepta un único escenario allowlisted por invocación y ejecuta el método correspondiente con `-Dtest=Clase#método`. `e-run-supervisor.ps1` usa `Invoke-EPilotSequential`, arranca y espera cada método separado, procesa target solo para el escenario actual y avanza únicamente tras confirmar un XML Surefire fresco con exactamente un test, sin failure/error/skip y código de salida cero. Una falla infraestructura o cualquier resultado no clasificado termina el proceso antes del siguiente escenario, independientemente de `skipAfterFailureCount`. P01 permite continuar solo cuando sus aserciones demuestran la espera por lock en history y SQLSTATE PostgreSQL `55P03` de `lock_timeout`; un error de Docker/arranque o cualquier otra excepción produce error Surefire y detiene P02–P04. Las pruebas puras modelan P01 controlado (continúa), infraestructura en P01 (no inicia P02), error en P02 (no inicia P03/P04), orden completo y resultado fuera de contrato. `e-broker-core.tests.ps1`: **62 decisiones pasadas**, sin Docker/DB.

**Rollback tardío P04.** P04 reutiliza el patrón de `EPreV18GuardIT.flywayRollbackRestoresSeedsAfterTheirRemovalWhenLaterDdlTimesOut`: abre una transacción independiente y retiene un lock sobre `report_disclaimer_version_seq`; Flyway session-lock ejecuta V18, y el test observa que llega al `ALTER SEQUENCE ... SET SCHEMA` posterior a las operaciones de escritura/transformación antes del `lock_timeout=8s`. Solo acepta SQLSTATE `55P03`, exige que la sesión advisory del migrador se haya liberado y compara un snapshot de historial, seeds, usuarios, esquema físico y columnas antes/después para demostrar rollback completo. No modifica V18 ni configura la migración como no transaccional.

**Verificación después de los cambios:** parse de 12 scripts PowerShell sin errores; batería pura broker **62/62**; `mvnw -o -DskipTests test-compile` **BUILD SUCCESS**, 109 fuentes de test compiladas; regresión pura D.5 de 38 clases **198/198**, 0 fallos/errores/omitidas, **BUILD SUCCESS**; `git diff --check` limpio. El scope y los destinos todavía no se han usado para PostgreSQL.

**Scope nuevo, borrador pendiente de aprobación:** ID `E01E-d37014ed356547f797bb`, SHA-256 `2852fe55c9f66c4d69f8436308c6ba57cbfd1f13a7f2e21648a936182de2d342`, archivo `C:\Users\HP\AppData\Local\Temp\identipat-e01e_741a2b8ef1224493\scope.draft.json`, run `e01e_741a2b8ef1224493`. Vigencia UTC `2026-12-19T17:15:25.4179114Z`–`2026-12-20T01:15:25.4179114Z` (19/12, 12:15–20:15 Lima). Solo `pilot_p01`–`pilot_p04`/`d5_pilot_p01`–`d5_pilot_p04`, máximo cuatro destinos V18 y cero V17; P01 `transactional`, P02–P04 `session`; PG16 local exacta, contexto `desktop-linux`, `localhost:55433`, bind únicamente loopback en el broker, TLS efímero y roles `d5_control`/`d5_migrator`/`d5_runtime`. Raíces privadas nuevas: `C:\Users\HP\AppData\Local\Temp\identipat-e01e_741a2b8ef1224493\{approvals,digests,secrets,receipts,evidence}`. El fixture externo tiene SHA `f79bf81a92c315b3844eee6d057086dedf693dd46a1f942aaaaae81e9b184dab`.

Hashes aprobables del scope: broker core `5f490b06719cf3f1e5e7d59af9528567b0410d566b448fc7f8d7c997d824818e`; broker CLI `57f54f85be673aeb92bc6c72d7b31f6d8addf82686f5b5d340d1b7844e0bb14e`; supervisor `8f67ae6e06824ccb01bc9d0cbc539d782e18124cf9131ebf147738ad617230f8`; runner `e6eb7844d6230e9ff9f084d800fbf7ee0b048db851acf012b710038ca7ddb695`; test piloto `05e909cef0ae6665050065a7b66cb8be45050a2cb1ad84d503bd2779ef248636`; harness `c3b8d3e1ca772c9da48e88ca5cf73bdbe8046ddc8a6980caf62877f47c2c1631`; `ProvisioningTarget` `50afbb8afc9cbb7a881e28ee55ca04024d7d2f6286b4138594077f34e56c818b`; V18 `200786eeb38e806512475eb9bbd20d04b1ab9ab1d40b8fda9886301587c3d565`. Ningún escenario se iniciará hasta aprobación expresa de este ID/SHA.

## 18. Corrida aprobada y nuevo scope

El scope aprobado `E01E-d37014ed356547f797bb`/`2852fe55c9f66c4d69f8436308c6ba57cbfd1f13a7f2e21648a936182de2d342` pasó vigencia, integridad y hashes antes de correr. P01, P02 y P03 se ejecutaron en orden; cada hijo Maven produjo exactamente un test aprobado antes de permitir el siguiente. P01 observó el wait de `flyway_schema_history` (waiter PID 205/app `pilot_p01_5`; blocker PID 203/app `pilot_p01_4`, `AccessShareLock`) y pasó con lock_timeout SQLSTATE 55P03, dejando la historia en V17. P02 aplicó y validó V18 con lock de sesión. P03 comprobó dos migradores concurrentes: uno aplicó V18 y el otro observó V18 ya aplicada.

P04 no se ejecutó. Su hijo Maven seleccionó el nombre antiguo del método y terminó `BUILD SUCCESS` con cero tests. El supervisor exigió el único método esperado en XML fresco, rechazó ese resultado y paró la secuencia antes de crear el contenedor/base P04 o emitir target/receipt. No quedaron escenarios posteriores. El scope y destinos lógicos de esa corrida se consumen; no repetir P01–P03.

La raíz externa del scope consumido conserva logs stdout/stderr individuales, `connections.private.jsonl` (SHA-256 `cf90d3424171dd141b42879c04e85f78e8967e229598c1b520b22952f05e9c3d`), tres receipts/targets y `pilot-run-summary.json` (SHA-256 `9e254277448389eac4d505ef0556bbf89cf71aa938695c0df5148439c2783ee1`). Stdout P01/P02/P03/P04: `d5ea39c65c782c8880146bd7c30cd84bd3debed1439b6b8863e57ccb74cef203`, `45ede3a9193d8763c63bcdf0d9d4422bcead73827a0e3515d5444cec35671ad5`, `3f40f914ee60d411391d64bb49dfa0e94262858787a25f5b118e7b4adee8d4d1`, `941cd5ee8133ced789231633886a0c36900030a6bbd7cccab99885b8c124a46b`. El XML único disponible quedó del último P03; el supervisor corregido archivará un XML separado por escenario. El puerto 55433 se usó correctamente por los tres contenedores y quedó libre tras cleanup.

Se centralizó el mapa allowlisted `Get-EPilotTestMethod`; runner y supervisor lo consumen. La aserción pura `Assert-EPilotSurefireSuccess` exige XML raíz correcto, un único test, método correcto y cero fallos/errores/omitidas. El supervisor guarda XML individual antes de continuar. La batería pura pasa **71 decisiones**; compilación Maven **BUILD SUCCESS**; regresión D.5 de 38 clases **198/198**; parse de 12 scripts y `git diff --check` limpios.

**Scope nuevo pendiente de aprobación:** ID `E01E-9eb99c3a1a6f40729049`, SHA-256 `fa68a73a39680f6142a1193c147a9f802a072fa44360c726a1ff559facb272bc`, ruta `C:\Users\HP\AppData\Local\Temp\identipat-e01e_60bd1b809a424a0c\scope.draft.json`, run `e01e_60bd1b809a424a0c`, vigente UTC `2026-12-19T17:33:17.4966850Z`–`2026-12-20T01:33:17.4966850Z` (19/12 12:33–20:33 Lima). Exclusivo `pilot_p01`–`pilot_p04`/`d5_pilot_p01`–`d5_pilot_p04`, cuatro V18 y cero V17; P01 transactional y P02–P04 session; PG16 local en Docker `desktop-linux`, `localhost:55433` (bind probado), TLS efímero y roles sintéticos. Raíces nuevas en `C:\Users\HP\AppData\Local\Temp\identipat-e01e_60bd1b809a424a0c\{approvals,digests,secrets,receipts,evidence}`. Hashes: core `5acd3985cc541b47ae6959ad9b878f145057e3cd82635650350d5dbd18d77c90`; CLI `57f54f85be673aeb92bc6c72d7b31f6d8addf82686f5b5d340d1b7844e0bb14e`; supervisor `39041e6d09391b72d7e13d955d01470f6cd2afaffa7ee79af6bfb05c1d02cdb3`; runner `19a1665b3d63d3e4d31bfe442b2ec0ae15513d4df0cf7377a67b1a9c0c95c3ce`; test `05e909cef0ae6665050065a7b66cb8be45050a2cb1ad84d503bd2779ef248636`; harness `c3b8d3e1ca772c9da48e88ca5cf73bdbe8046ddc8a6980caf62877f47c2c1631`; target `50afbb8afc9cbb7a881e28ee55ca04024d7d2f6286b4138594077f34e56c818b`; V18 `200786eeb38e806512475eb9bbd20d04b1ab9ab1d40b8fda9886301587c3d565`; fixture `f79bf81a92c315b3844eee6d057086dedf693dd46a1f942aaaaae81e9b184dab`. No iniciar otra corrida sin aprobación expresa del nuevo ID/SHA.

El borrador `E01E-9eb99c3a1a6f40729049` queda sustituido; no está autorizado y no deben usarse sus raíces.

## 19. Scope final pendiente de aprobación

Se preparó este scope después de corregir y verificar el mapeo del selector P04, la validación estricta del reporte Surefire y la conservación de un XML por escenario. ID `E01E-42a262c625b34bfba9f3`, SHA-256 `3a79ea51ceb00e62a5592c8509bc40707470b279aeb7e6660a885f15817e2d2e`, run `e01e_f67d03c4308340af`, archivo `C:\Users\HP\AppData\Local\Temp\identipat-e01e_f67d03c4308340af\scope.draft.json`. Vigencia UTC `2026-12-19T17:39:36.3691159Z`–`2026-12-20T01:39:36.3691159Z` (Lima 19/12 12:39–20:39). Limita propósito `FLYWAY_LOCK_PILOT` a los cuatro escenarios exactos `pilot_p01`–`pilot_p04`, destinos sintéticos nuevos `d5_pilot_p01`–`d5_pilot_p04`, máximo cuatro V18 y cero V17; P01 usa lock transaccional y P02–P04 lock de sesión. Fija PostgreSQL 16 local, Docker `desktop-linux`, puerto `localhost:55433` con bind loopback, TLS efímero verify-full y roles `d5_control`/`d5_migrator`/`d5_runtime`. No autoriza la suite integral.

Raíces externas nuevas: `C:\Users\HP\AppData\Local\Temp\identipat-e01e_f67d03c4308340af\{approvals,digests,secrets,receipts,evidence}`. Fixture externo `C:\Users\HP\AppData\Local\Temp\identipat-pilot-fixture-802f623b60a6432787bc14361f9d3e8e.json`, SHA-256 `f79bf81a92c315b3844eee6d057086dedf693dd46a1f942aaaaae81e9b184dab`. El preflight al preparar el borrador confirmó la ventana e integridad del scope, hashes vinculados, HEAD D.5 `4cfd3cd902f31a3c4e3fe5af0f28719090dfdf6e`, Docker `desktop-linux`, imagen local PostgreSQL 16 ID `sha256:f1c3376c26f2609ab9f29f71f824103fe2fcd8ee0346485cb6122a4f93df6f94`, y ausencia de listener/contenedor publicado en 55433. La publicación HTTP real en loopback ya se había comprobado con el contenedor temporal de diagnóstico autorizado; no se inició PostgreSQL para este scope.

Hashes vinculados: broker core `a6bfffbbbb2e47d89b3af22fed8587a289dfcee89232fca530586462b4c1bab7`; broker CLI `57f54f85be673aeb92bc6c72d7b31f6d8addf82686f5b5d340d1b7844e0bb14e`; supervisor `82d854a8856a0f23697fc2d35db7de35839d3b98454a171f9f177b69a19bef2b`; runner `19a1665b3d63d3e4d31bfe442b2ec0ae15513d4df0cf7377a67b1a9c0c95c3ce`; test piloto `05e909cef0ae6665050065a7b66cb8be45050a2cb1ad84d503bd2779ef248636`; harness `c3b8d3e1ca772c9da48e88ca5cf73bdbe8046ddc8a6980caf62877f47c2c1631`; `ProvisioningTarget` `50afbb8afc9cbb7a881e28ee55ca04024d7d2f6286b4138594077f34e56c818b`; V18 `200786eeb38e806512475eb9bbd20d04b1ab9ab1d40b8fda9886301587c3d565`; fixture `f79bf81a92c315b3844eee6d057086dedf693dd46a1f942aaaaae81e9b184dab`.

Este borrador requiere aprobación expresa del ID y SHA exactos. No se ha iniciado ninguna operación dinámica con él.

El scope `E01E-42a262c625b34bfba9f3` quedó consumido al iniciar P01 y ya no autoriza otra ejecución. La corrida se detuvo fail-fast; no se reutiliza.

## 20. P01 detenido por falso rechazo del supervisor; nuevo scope

El scope aprobado `E01E-42a262c625b34bfba9f3`/`3a79ea51ceb00e62a5592c8509bc40707470b279aeb7e6660a885f15817e2d2e` pasó preflight de vigencia, integridad, fixture, inventario, herramientas y entorno. P01 ejecutó exactamente un método y Surefire reportó tests=1, failures=0, errors=0, skipped=0. El test reprodujo el bloqueo acotado esperado de history y aceptó SQLSTATE 55P03; el broker emitió el target P01. P02–P04 no iniciaron.

**Causa del paro:** PowerShell adapta `XmlElement.Name` al atributo XML `name` cuando el elemento raíz lo tiene. Surefire usa ese atributo para `com.mnk.identipatia.provisioning.e.FlywayLockPilotIT`; el guard interpretó ese valor como el nombre del elemento raíz y rechazó un XML válido. El test y la migración controlada de P01 pasaron, pero el supervisor no pudo registrar ese éxito y detuvo correctamente la secuencia. Se corrigió la comparación a `DocumentElement.LocalName` y se agregó prueba pura con el formato de raíz Surefire real. No se cambiaron migraciones ni configuración productiva.

La evidencia privada del scope consumido incluye XML P01 SHA `39efb9934f914b99fa8085617a18abc97c69af7bee41df8b8fbace5637910760`, log Maven SHA `aab6762ff38e0307a3b78775601f6fc9efd9dcadfb2f4d7f9706930385e00e6e`, conexiones instrumentadas SHA `3e8c9dc2798d58c5d3bbc3ccd0e0f9692b5efbc64f857b2394d9e4b4ff550f33`, broker SHA `11086cafe3caba4fee878fcaeb5af795593cd8fc72abd28e548858d4f8f26894` e incidente SHA `b0e3854d1e80f125c218520170ccb9e2f2ec7da6e35223547d96435b1723b2f6`. P01 produjo `target.receipt.json`; al cierre no quedaron contenedores publicados ni listener en 55433. No se repiten P01 en ese inventario.

**Verificación de la corrección:** `e-broker-core.tests.ps1` pasó **72 decisiones**, incluido el XML con atributo `name`; Maven Wrapper offline `-DskipTests test-compile` terminó `BUILD SUCCESS`; la regresión D.5 de 38 clases terminó **198/198**, cero failures/errors/skips; 12 scripts PowerShell parsearon sin error; `git diff --check` limpio.

**Nuevo borrador exclusivo, pendiente de aprobación:** ID `E01E-f281a8b77bf145d1b872`, SHA-256 `d24ec14a4cd627c4525752e50583d160f8f43e5db89cf992976c4462ff50ccc5`, ruta externa `C:\Users\HP\AppData\Local\Temp\identipat-e01e_036aaa2b37fe4ae3\scope.draft.json`, run `e01e_036aaa2b37fe4ae3`; vigencia UTC `2026-12-19T17:56:34.0681364Z`–`2026-12-20T01:56:34.0681364Z` (Lima 19/12 12:56–20:56). Solo autoriza FLYWAY_LOCK_PILOT: destinos nuevos `d5_pilot_p01`–`d5_pilot_p04`, exactamente P01–P04, máximo V18=4/V17=0; P01 lock transaccional y P02–P04 lock de sesión; PostgreSQL 16 local, Docker `desktop-linux`, localhost/loopback 55433, TLS efímero verify-full y roles d5_control/d5_migrator/d5_runtime. Raíces frescas `C:\Users\HP\AppData\Local\Temp\identipat-e01e_036aaa2b37fe4ae3\{approvals,digests,secrets,receipts,evidence}`. Fixture externo nuevo SHA `f79bf81a92c315b3844eee6d057086dedf693dd46a1f942aaaaae81e9b184dab`.

Preflight de borrador: SHA e identidad del scope confirmados; vigencia vigente; inventario y cuota exactos; 9 hashes de herramientas/fuentes y fixture coinciden; commit D.5 `4cfd3cd902f31a3c4e3fe5af0f28719090dfdf6e`; Docker CLI y contexto `desktop-linux` coinciden; imagen PostgreSQL 16 `sha256:f1c3376c26f2609ab9f29f71f824103fe2fcd8ee0346485cb6122a4f93df6f94`; 55433 sin listener ni contenedor publicado. La disponibilidad real de bind HTTP loopback se verificó previamente con el contenedor temporal aprobado. Hashes del scope: core `326aa1739e539991adf4b812dd338acb72a38ecabc0034779af1f569a82d0ee5`; broker CLI `57f54f85be673aeb92bc6c72d7b31f6d8addf82686f5b5d340d1b7844e0bb14e`; supervisor `82d854a8856a0f23697fc2d35db7de35839d3b98454a171f9f177b69a19bef2b`; Maven runner `1d0a66b7f4f59ea378bd07681ae6d611177190e76589304ae5e314dd2c9c9ea4`; runner piloto `19a1665b3d63d3e4d31bfe442b2ec0ae15513d4df0cf7377a67b1a9c0c95c3ce`; test `05e909cef0ae6665050065a7b66cb8be45050a2cb1ad84d503bd2779ef248636`; harness `c3b8d3e1ca772c9da48e88ca5cf73bdbe8046ddc8a6980caf62877f47c2c1631`; `ProvisioningTarget` `50afbb8afc9cbb7a881e28ee55ca04024d7d2f6286b4138594077f34e56c818b`; V18 `200786eeb38e806512475eb9bbd20d04b1ab9ab1d40b8fda9886301587c3d565`. El borrador no autoriza ejecución dinámica; se requiere aprobación expresa del ID y SHA exactos.

## 21. Piloto FLYWAY_LOCK_PILOT completado

El 19/12/2026 se ejecutó el sobre aprobado `E01E-f281a8b77bf145d1b872`, SHA-256 `d24ec14a4cd627c4525752e50583d160f8f43e5db89cf992976c4462ff50ccc5`. El preflight confirmó vigencia, hashes vinculados, inventario y custodia, imagen PostgreSQL 16 local y puerto 55433 disponible. El supervisor completó P01–P04 en orden estricto y archivó un XML Surefire por escenario antes de avanzar. Cada XML acredita un método ejecutado y cero fallos, errores u omisiones. Se cotejaron los cuatro recibos target.

| Escenario | Resultado | SHA-256 del XML Surefire |
|---|---|---|
| P01 | Reprodujo el bloqueo del historial Flyway con lock consultivo transaccional, agotó la espera con SQLSTATE 55P03 y conservó V17. La sesión bloqueante PID 191 (`pilot_p01_4`) retenía `AccessShareLock`. La sesión en espera era PID 193 (`pilot_p01_5`). | `f21ad4995c3dbb03b83acc7d205a7d79c1b5e49dfea1ae107b3499ab5093ad08` |
| P02 | Con `flyway.postgresql.transactional.lock=false`, V18 se aplicó y dejó 18 migraciones exitosas en el historial. | `a979f39d8b5fad40cbc699b8e950e77611b563ac3db788db81b2fbb26eb5b56f` |
| P03 | Ambos migradores concurrentes terminaron sobre el mismo historial. El muestreo observó un único titular del lock consultivo y el historial terminó con 18 migraciones exitosas. | `81d260e2a7f7945a683bffa4a135cd243bd8915630852e7e39a16f4fed0c3e63` |
| P04 | V18 llegó al `ALTER SEQUENCE` posterior a las escrituras, agotó la espera con SQLSTATE 55P03 y restauró el snapshot previo, incluido el historial. La consulta posterior confirmó cero locks consultivos de Flyway para el escenario. | `a508c4173e1f9579350edaa01a802e7675b7d864693523c15fbff395e3742de5` |

La custodia externa del run `e01e_036aaa2b37fe4ae3` conserva XML, stdout y stderr individuales bajo `evidence`, recibos bajo `receipts` e instrumentación JDBC en `evidence/connections.private.jsonl` con SHA-256 `3e2dbf2986a7825a308621bcdfce0890b4cffc3078367f87f56feee61b965f7f`. Al cierre se observaron cero contenedores publicados y cero listeners en 55433. El sobre queda consumido.

El piloto confirma que el lock consultivo de sesión permite aplicar V18 y conserva la exclusión observada entre migradores y el rollback ante el fallo tardío. P04 verificó directamente la liberación tras una excepción. P03 demostró que el segundo migrador pudo continuar tras el primero. P02 no incluyó un recuento de locks después del éxito. F2-BD-01E sigue en estado parcial porque la suite integral queda pendiente. V1–V18, la configuración productiva de Flyway y las guardas de D.4 permanecen intactas.

## 22. Corrección definitiva y sobre integral pendiente de aprobación

Tras la aprobación de P01–P04 (§21), `ProvisioningRunner.flywayOptions()` aplica `flyway.postgresql.transactional.lock=false` con `FluentConfiguration.configuration(Map)` de Flyway 9.22.3. El ajuste usa locks consultivos de sesión para coordinar migradores. V18 conserva su transacción y sus locks SQL. `EIsolatedDatabase` comparte esa configuración en staging V17, intentos V18 y P02–P04. P01 conserva la selección explícita del lock consultivo transaccional como control de reproducción. La corrección preserva V1–V18, `BoundFlywayDataSource`, sus seis GUC, la identidad, OID, TLS, roles y demás guardas D.4.

La nueva prueba de `ProvisioningRunnerTest` consulta la extensión PostgreSQL efectiva y exige lock consultivo de sesión y ejecución de migraciones dentro de una transacción. Maven Wrapper offline completó `test-compile` y la regresión pura D.5 de 38 clases con 199 pruebas y cero fallos, errores u omisiones. El broker pasó 75 comprobaciones puras, entre ellas la aceptación de los hashes de aprovisionamiento y el rechazo de un hash de runner alterado. El piloto aprobado de §21 aporta la evidencia dinámica y no se repitió tras la corrección.

El supervisor comprueba los hashes de `ProvisioningRunner`, `ProvisioningTarget`, `EIsolatedDatabase` y V18 antes de ejecutar Maven. El broker vuelve a comprobar esos hashes antes de cada emisión. Se mantienen el inventario por propósito, las aprobaciones individuales y el paro ante errores de supervisión o rechazo del broker.

**Sobre E_INTEGRAL pendiente de aprobación.** ID `E01E-8ce29b9e49514a6e9340`, SHA-256 `80125ed82d6482bdc53c7edbd6980469483974ee5c75b1debad8c5f5aee8e8a3`, run `e01e_7f0c81583f5d4134`. Inventario E01–E09 de 162 escenarios sintéticos, 152 V18 y 10 V17. Los V18 tienen fases `target`, `manifest` y `open`, y los V17 solo `target`. El sobre excluye el piloto y los históricos de otros alcances. Vigencia el 19/12/2026 de 13:17:31 a 21:17:31 Lima.

- Scope `C:\Users\HP\AppData\Local\Temp\identipat-e01e_7f0c81583f5d4134\scope.draft.json`. Custodia nueva en esa raíz con `approvals`, `digests`, `secrets`, `receipts` y `evidence`.
- Fixture sintético externo `C:\Users\HP\AppData\Local\Temp\identipat-integral-fixture-12665cdd02654275aedd0424397c0497.json` con SHA-256 `f79bf81a92c315b3844eee6d057086dedf693dd46a1f942aaaaae81e9b184dab`.
- Docker Desktop `desktop-linux`, PostgreSQL 16 local de imagen `sha256:f1c3376c26f2609ab9f29f71f824103fe2fcd8ee0346485cb6122a4f93df6f94`, `localhost:55433` en loopback, TLS efímero `verify-full` y roles `d5_control`, `d5_migrator` y `d5_runtime`.
- El preflight observó cero contenedores publicados y cero listeners en 55433. Se comprobó y liberó un bind TCP exclusivo en `127.0.0.1:55433`. La publicación efectiva mediante Docker quedó acreditada en el piloto previo.
- Los hashes de herramientas y fuentes están en el JSON. `ProvisioningRunner` tiene SHA-256 `e6f45ba7cd18b84ded50d99c2cd37ffb8083d69d8768a257d78c1f6cc1512040` y `EIsolatedDatabase` tiene SHA-256 `448915923b021ff070360e7043e6adb2c915499c213703867fa388c9bede36ba`.

Antes de iniciar el supervisor, se requiere aprobación expresa del ID y SHA-256 de este sobre y un nuevo preflight de vigencia, hashes, entorno y puerto. La preparación del sobre no inició la corrida integral.

## 23. Corrida integral detenida antes de open

El 19/12/2026 se ejecutó una vez el sobre aprobado `E01E-8ce29b9e49514a6e9340` con SHA-256 `80125ed82d6482bdc53c7edbd6980469483974ee5c75b1debad8c5f5aee8e8a3`. El preflight verificó vigencia, hashes de fuentes, herramientas y fixture, custodia vacía, inventario de 152 V18 y 10 V17, HEAD D.5, imagen PostgreSQL 16 en Docker `desktop-linux`, ausencia de overrides y enlace exclusivo a `127.0.0.1:55433`. El supervisor terminó con código 1 a las 13:32:02 Lima, dentro de la vigencia. Al cierre se observaron cero contenedores publicados en 55433 y cero listeners. El sobre queda consumido.

| Etapa de `admission_http_1` | Evidencia |
|---|---|
| Target | Recibo emitido. Observación, documento y digest conciliados. |
| V1–V18 | Flyway aplicó y validó 18 migraciones. El log registró V18 como versión final. |
| Manifest | Recibo emitido. Observación, documento y digest conciliados y vinculados con el mismo target e identidad del contenedor. |
| Bootstrap | La llamada de bootstrap retornó antes de entrar en `PrivilegePlan.prepare`. El intento no acredita todas las comprobaciones de aceptación E03. |
| Open | La comprobación de derechos falló en `PrivilegePlan.prepare` antes de escribir la observación de apertura. Cero recibos open y cero cadenas completas. |

La excepción original de PostgreSQL fue `schema ""USR_IDENTIPAT_IA"" does not exist`. La traza localiza el fallo en `PrivilegePlan.requireRights` al ejecutar el chequeo `has_schema_privilege`. El parámetro de esquema se pasa como un texto que contiene las comillas SQL del identificador. PostgreSQL busca esas comillas como parte del nombre. `RuntimeDatabaseChecks` usa el mismo patrón en controles posteriores que esta corrida no alcanzó. Corregir ese contrato de consulta requiere revisión y autorización separadas, preservando las comprobaciones de derechos. El supervisor detuvo Maven y el broker al detectar los errores de Surefire. No se continuó con otro destino.

Surefire generó un único XML fresco, `AnalysisAdmissionHttpIntegrationTest`, con 4 casos, 4 errores, 0 fallos de aserción y 0 omitidos. El primer caso falló al preparar el contexto. Los otros tres errores se deben al umbral de fallos del contexto Spring y no acreditan destinos adicionales. La custodia privada de `e01e_7f0c81583f5d4134` conserva el XML con SHA-256 `e0aeab250c70446d1c2b73799e8b91ac6af472a62322cccb1c27d9f384c8e84c`, los dos recibos, logs privados y `integral-reconciliation.json` con SHA-256 `b5d7b5681332199f113617520a9a55986faa7e581359ff02b3682c2a201c4b81`. No quedaron destinos V17 ejecutados ni pruebas históricas en esta corrida.

| Criterios | Estado |
|---|---|
| E-V01 | Preflight y baseline local verificados. |
| E-V02 | Sobre aprobado y controles puros previos conformes. Conciliados 2 de 466 recibos previstos. |
| E-V03 / E01 | Evidencia parcial de migración y validación en un destino. Clase de contrato físico sin XML fresco. |
| E-V04 / E02 | Diez escenarios V17 pendientes. |
| E-V05 / E03 | Evidencia parcial del arranque de bootstrap. Aceptación pendiente. |
| E-V06 / E04 | Bloqueado en la comprobación de derechos previa a open. |
| E-V07 / E05 | Main, RuntimeGate e Hibernate pendientes. |
| E-V08 / E06 | Auditoría por escritor y acceso pendientes. |
| E-V09 / E07 | Flujos HTTP sin validar. La clase de admisión terminó en errores de contexto. |
| E-V10 / E08 | Concurrencia funcional y resultados pendientes. |
| E-V11 / E09 | Consultas y retención pendientes. Históricos bajo alcance independiente. |
| E-V12 | Evidencia de parada preservada y custodia conciliada. Cierre integral pendiente. |

Estado F2-BD-01E **PARCIAL**, con bloqueo en la preparación de privilegios. V1–V18 y las guardas D.4 quedaron intactas durante esta corrida.

## 24. Corrección del nombre de esquema en los controles ACL

`PrivilegePlan.requireRights` y `RuntimeDatabaseChecks.requireRuntimeRights` enlazan `SchemaContract.SCHEMA` mediante JDBC en la variante `text` de `has_schema_privilege`. El valor es exactamente `USR_IDENTIPAT_IA`, con sus mayúsculas. Las consultas de tabla y secuencia conservan las referencias calificadas con comillas de identificador. Las comprobaciones de base usan `current_database()` o un nombre literal enlazado. Las conversiones a `regnamespace` conservan las comillas porque interpretan un identificador SQL. La matriz ACL, la preparación dentro de su transacción y la autorización independiente para habilitar CONNECT siguen intactas. Véase la [referencia de PostgreSQL 16](https://www.postgresql.org/docs/16/functions-info.html#FUNCTIONS-INFO-ACCESS-TABLE).

El intento anterior (§23) probó en `admission_http_1` la aplicación y validación de V1–V18 y la aplicación exitosa del bootstrap inicial, que tuvo que devolver `true` para que el harness alcanzara `PrivilegePlan.prepare`. Los recibos target y manifest están conciliados. La excepción de representación ocurrió al verificar derechos, antes de crear la observación open. Esa evidencia sigue siendo parcial para E03 y E04.

Maven Wrapper offline completó `test-compile` y 200 pruebas puras de 38 clases, con cero fallos, errores u omisiones. La nueva prueba de `PrivilegePlanTest` verifica el parámetro de esquema exacto y la calificación de tablas y secuencias. También exige rechazo ante CREATE indebido o falta de USAGE. El broker completó 76 comprobaciones puras, incluida la detección de cambios en `PrivilegePlan` frente al hash del sobre. `EProvisioningContractIT` agrega una comprobación PostgreSQL de nombre exacto, OID y ACL al destino ya contemplado. Esa comprobación dinámica queda pendiente de la corrida integral.

**Sobre E_INTEGRAL pendiente de aprobación.** ID `E01E-82820afe019a446faeb8`, SHA-256 `ee6f926f52bad2c7d93c5016cfc52908f2aaabec053bb850d7acc6cf373e538d`, run `e01e_6098d3437fba4b13`. Inventario E01–E09 de 162 destinos sintéticos nuevos, 152 V18 y 10 V17. V18 conserva target, manifest y open individuales. V17 conserva la autorización target. Vigencia el 19/12/2026 de 13:40:22 a 21:40:22 Lima.

- Scope `C:\Users\HP\AppData\Local\Temp\identipat-e01e_6098d3437fba4b13\scope.draft.json`. Custodia nueva en esa raíz con `approvals`, `digests`, `secrets`, `receipts` y `evidence`.
- Fixture sintético externo `C:\Users\HP\AppData\Local\Temp\identipat-integral-fixture-e6b3622ab9444399a7904f4132de2806.json` con SHA-256 `f79bf81a92c315b3844eee6d057086dedf693dd46a1f942aaaaae81e9b184dab`.
- Docker `desktop-linux`, PostgreSQL 16 local, imagen `sha256:f1c3376c26f2609ab9f29f71f824103fe2fcd8ee0346485cb6122a4f93df6f94`, TLS efímero `verify-full`, roles sintéticos D.4 y puerto 55433. Se observó el puerto sin listeners ni contenedores publicados y se completó y liberó un bind exclusivo en `127.0.0.1:55433`.
- El supervisor y el broker verifican los hashes antes de ejecutar el runner y antes de publicar aprobaciones, respectivamente. SHA-256 de `PrivilegePlan` `5c36595894f769f269209ef3b7c87e8c59d981235c9bc30c442151f5e80f658d`, de `RuntimeDatabaseChecks` `ad333370bb1f2f13e7c60a585a71951d0e2422e7a07c24b064a3f885f45801e4` y de `EProvisioningContractIT` `21bf893a1dbf1399bbf6e030aec91188830a9c99dfc92cbbedfa835da539c573`. Los demás hashes vinculados constan en el sobre.

La ejecución requiere aprobación expresa del ID y SHA-256 y un nuevo preflight. Los históricos conservan su alcance independiente. El sobre anterior y su destino quedaron consumidos.

## 25. Corrida integral detenida por verificación del fixture en open

El 19/12/2026 se ejecutó el sobre aprobado `E01E-82820afe019a446faeb8` con SHA-256 `ee6f926f52bad2c7d93c5016cfc52908f2aaabec053bb850d7acc6cf373e538d`. El preflight confirmó vigencia, contenido del scope, fixture, inventario de 152 V18 y 10 V17, HEAD, hashes de herramientas y fuentes (incluidos PrivilegePlan y RuntimeDatabaseChecks), Docker `desktop-linux`, imagen PostgreSQL 16 y enlace exclusivo a `127.0.0.1:55433`. El supervisor salió con código 1 a las 13:44:56 Lima, antes del vencimiento. Al cierre se observaron cero publicaciones Docker y cero listeners en 55433. El sobre y su destino quedan consumidos.

| Paso de `admission_http_1` | Evidencia |
|---|---|
| Target | Recibo emitido y conciliado con observación, documento y digest. |
| Flyway | V1–V18 aplicadas y las 18 migraciones validadas. |
| Manifest | Recibo emitido y conciliado. La observación open posterior coincide en operación, OID y digest de manifest. |
| Bootstrap y preparación ACL | El harness aplicó el bootstrap y retornó de `PrivilegePlan.prepare` antes de escribir la observación open. Esto acredita que superó la comprobación de privilegios que falló en §23. |
| Open | El broker rechazó la observación al cotejar el fixture con las filas observadas de PostgreSQL. La evidencia contiene un rechazo y cero documentos, digests o recibos open emitidos. |
| CONNECT y RuntimeGate | La secuencia no llegó a la habilitación de CONNECT ni a RuntimeGate. La comprobación independiente del broker previa al cotejo del fixture exigió CONNECT cerrado. |

El broker informó `Approved fixture differs from independent database state` en `Assert-DbFields`, invocado por `Assert-BootstrapRows`. El error es común a las comparaciones de campos de guías, aviso, documento legal, historia legal y ADMIN. El registro de rechazo no distingue tabla ni campo y el contenedor ya se cerró. La evidencia permite localizar la comprobación que rechazó open, pero no identificar qué campo difirió ni atribuirlo al dato persistido o a su representación en el observador. Se conservó el rechazo sin divulgar los contenidos del fixture observado.

La custodia externa `e01e_6098d3437fba4b13` conserva los logs, la observación open fallida, los dos recibos y `integral-reconciliation.json` con SHA-256 `d5cdb6e3c894a521c88c402500978b15094b17d2218d808307a661247a856941`. SHA-256 de los recibos target y manifest: `2c5b507922510a41e36310bf7d6a67aae94ad93bce2babb4bbd1b60963bb7593` y `70839414943445ad5134e790d7d440a153d15872d86484ff3910bb29af354591`. SHA-256 del rechazo open: `e61099deeaf31b1c99cc1bd9ff4db201f80ca71e713edbde0a55b7ea9e48d877`. El supervisor detuvo Maven al recibir el rechazo. No se generaron XML Surefire frescos ni se inició otro destino.

Para E01 y E03 queda evidencia parcial de migración y bootstrap. Para E04 se acredita la preparación ACL previa a la apertura y que el gate de autorización detuvo la secuencia. E02 y E05–E09 quedan pendientes de validación dinámica. Solo se conciliaron 2 de los 466 recibos previstos. La validación integral permanece **PARCIAL**. Los históricos conservan su alcance independiente.

## 26. Corrección del transporte de las filas observadas por el broker

La evidencia privada de §25 conserva el rechazo genérico de `Assert-DbFields`, los recibos target y manifest y la observación open. No conserva las filas observadas ni identifica la tabla y el campo exactos del rechazo. En el harness, el bootstrap inicial y la verificación idempotente del contenido habían pasado antes de `PrivilegePlan.prepare` y de la observación open. La revisión cotejó las columnas de guías, contadores, aviso, documento legal, historial legal y ADMIN con las inserciones y verificaciones de `BootstrapRunner`. Las referencias, campos de texto y versiones comparados por el broker corresponden al fixture aprobado. No se encontró evidencia de contenido incorrecto persistido.

Se reprodujo el defecto con el modo real de lanzamiento, un PowerShell supervisor con salida redirigida que invoca a un PowerShell hijo, y un emisor nativo de bytes UTF-8. El hijo usa IBM850 al leer stdout. Al repetir el transporte con una fila sintética construida a partir del fixture aprobado y validado por SHA-256, el código anterior alteró `TC_GUIA_PROTECCION.VC_DESCRIPCION_CORTA` y `TC_GUIA_PROTECCION.CL_CONTENIDO_PASOS_HTML`. El transporte corregido conservó ambos campos exactamente. El resultado redactado del ensayo tiene SHA-256 `44b1391a4303d419a80ecb3ca53fc9da59f25b360eb738a3cb319cdc7af2f2c7`. Esto reproduce el defecto en dos campos comparados durante el primer cotejo. La evidencia de §25 no permite saber cuál comparó primero el broker en la ejecución fallida.

La consulta independiente obtiene el mismo JSON de PostgreSQL como bytes UTF-8 codificados en hexadecimal ASCII. El broker valida ese envoltorio y decodifica UTF-8 estricto antes de interpretar el JSON. La lectura conserva cadenas de fechas como texto y no convierte los valores observados a texto para compararlos. `Assert-DbFields` compara cadenas ordinalmente, enteros JSON como enteros y booleanos como booleanos. Distingue ausencias, nulos, tipos y valores distintos. Rechaza diferencias de mayúsculas, composición Unicode, espacios y saltos de línea. Los campos de fecha del fixture que no estaban en el cotejo independiente siguen cubiertos por las verificaciones tipadas del bootstrap. Ante una discrepancia, el error y el recibo de rechazo registran tabla, campo, tipo esperado, tipo observado y categoría, sin incluir valores.

La corrección preserva los bytes del fixture aprobado, los datos producidos por bootstrap, la política de publicación open y el orden que mantiene CONNECT cerrado hasta una autorización válida. Maven Wrapper offline completó `test-compile` y 200 pruebas puras en 38 clases con cero fallos, errores u omisiones. El broker pasó 95 comprobaciones puras, incluidos el caso IBM850, JSON y UTF-8 inválidos, texto Unicode, saltos de línea, tipos, nulos y diagnóstico redactado. El open dinámico queda pendiente de la corrida integral con el nuevo operador de transporte.

**Sobre E_INTEGRAL pendiente de aprobación.** ID `E01E-06310be31b79413f8d3e`, SHA-256 `8cb5d70e4b522dc92d982949c3a10fc4882bd584546ea206d1199a92449ee00c`, run `e01e_0589d3bdddd44ce3`. Inventario E01–E09 de 162 destinos sintéticos nuevos, 152 V18 y 10 V17. Vigencia el 19/12/2026 de 14:15:29 a 22:15:29 Lima.

- Scope `C:\Users\HP\AppData\Local\Temp\identipat-e01e_0589d3bdddd44ce3\scope.draft.json`. Custodia nueva con `approvals`, `digests`, `secrets`, `receipts` y `evidence`.
- Fixture externo nuevo `C:\Users\HP\AppData\Local\Temp\identipat-integral-fixture-53f6baca8a0048b6b8b36ffe4d81eb08.json` con los mismos bytes aprobados, SHA-256 `f79bf81a92c315b3844eee6d057086dedf693dd46a1f942aaaaae81e9b184dab`.
- Docker `desktop-linux`, PostgreSQL 16 local con imagen `sha256:f1c3376c26f2609ab9f29f71f824103fe2fcd8ee0346485cb6122a4f93df6f94`, TLS efímero verify-full y roles sintéticos D.4. Se verificó que 55433 carecía de listeners o publicaciones Docker y se completó y liberó un bind TCP exclusivo en `127.0.0.1:55433`.
- SHA-256 de `e-broker-core.psm1` `5e3125708014bff65dec02e3c955b0e1fa0470d67e5980c4ab1ad22742d5bd2f` y de `e-broker.ps1` `3699148fe65a6ddb4c128dc5bfc59a3db0ce7a85dc4f8b2a30d1f3afff724864`. Los demás hashes verificados constan en el sobre.

El sobre requiere aprobación expresa y un nuevo preflight antes de la ejecución. Los históricos conservan su alcance independiente.

## 27. Open conforme y parada durante el arranque Spring

El 19/12/2026 se ejecutó el sobre aprobado `E01E-06310be31b79413f8d3e` con SHA-256 `8cb5d70e4b522dc92d982949c3a10fc4882bd584546ea206d1199a92449ee00c`. El preflight verificó vigencia, inventario, integridad de fuentes y herramientas, fixture con los mismos bytes aprobados, custodia vacía, Docker `desktop-linux`, imagen PostgreSQL 16 y enlace exclusivo a `127.0.0.1:55433`. El supervisor detuvo Maven con código 1 a las 14:28:47 Lima, antes del vencimiento. Al cierre no se observaron contenedores publicados ni listeners en 55433. El sobre queda consumido.

`admission_http_1` aplicó y validó las 18 migraciones y completó target, manifest, bootstrap y autorización open. El broker emitió open después del cotejo independiente de las filas institucionales usando el transporte UTF-8 corregido y la comparación estricta. Se conciliaron los tres recibos con sus observaciones, documentos y digests, incluyendo la vinculación de operación, OID y manifest. El harness completó la apertura controlada, la conexión runtime con validación de identidad y `RuntimeGate.requireReady` antes de devolver el destino al contexto de pruebas. Hikari inició y se inicializó JPA. Esto no acredita el caso de arranque mediante main de E05.

El arranque de Spring se detuvo porque `TermsAcceptanceService` exige un bean `AuditValuesFactory` que el contexto no tiene registrado. `UserAuditConfiguration` instancia esa clase dentro de cada adaptador, pero esas instancias no son beans de ese tipo. No se modificó la configuración de auditoría durante la corrida.

Surefire alcanzó clases posteriores antes de que el supervisor detuviera el proceso. `AnalysisAdmissionServiceIntegrationTest` registró un fallo al publicar el mismo puerto, con Docker indicando que 55433 ya estaba asignado. El log alcanzó a registrar el inicio de `AudioAnalysisIntegrationTest` sin XML fresco para esa clase. Se observaron dos XML frescos, 16 casos con 16 errores, sin fallos de aserción ni omitidos. Solo se emitieron los tres recibos de `admission_http_1` y no se produjo una segunda cadena. Este avance entre clases muestra un límite del paro por monitoreo del supervisor combinado.

| Evidencia en la custodia de `e01e_0589d3bdddd44ce3` | SHA-256 |
|---|---|
| XML `AnalysisAdmissionHttpIntegrationTest`, 4 errores | `14616878ba9e2753bb2869e0bdd9b5248a46c6d544e6f3a0c6cbb662519d36b0` |
| XML `AnalysisAdmissionServiceIntegrationTest`, 12 errores | `95adf6845dfaf1aff8a236ceca3be953b3064338921da2875858cf7eaba339e0` |
| Recibo target | `d54c4cfe1b96e3779f763a1bc26947dbf5b82906d80cc22dd0640597e475d52f` |
| Recibo manifest | `ca058cb2ccb52f9220668a42165860c781f60b9d75337004d8dd61cf14922ea7` |
| Recibo open | `2ac0563c39113b4d303efc744be0dfe27d2a8313f3bc0d52140b66f47c3c3fb8` |
| Conciliación `integral-reconciliation.json` | `f430044beda03894bb504d23cb249206111ed9959f716186e26e08d3374b069a` |

E01, E03 y E04 tienen evidencia parcial del primer destino. E05 tiene evidencia de RuntimeGate desde el harness, con el caso de main pendiente. E07 y E08 no acreditan los flujos HTTP ni de concurrencia por los errores de inicialización. E02, E06 y E09 quedan pendientes. La validación integral permanece **PARCIAL**, con 3 de 466 recibos conciliados y una cadena completa de aprovisionamiento. Los históricos conservan su alcance independiente.

## 28. Registro de auditoría y parada de destinos en la JVM de pruebas

El responsable aprobó la evidencia dinámica de la cadena target, V1–V18, manifest, bootstrap, ACL, open, CONNECT y RuntimeGate del primer destino `admission_http_1`. Se preservan los tres recibos y sus hashes de §27, el cotejo del fixture, la identidad de conexión runtime y la ejecución de `RuntimeGate.requireReady` desde el harness. El caso de arranque desde main y la corrida integral siguen pendientes.

`UserAuditConfiguration` registra un solo `AuditValuesFactory` con el `Clock` UTC existente de `TimeConfig`. Los adaptadores JPA y JDBC reciben esa misma instancia. La revisión de D.2/D.3 identificó un segundo consumidor directo, `GuidanceViewService`, que se beneficia del mismo registro. Los adaptadores, `ClientIpResolver`, `HttpAuditContextFactory` y `TechnicalIdentityProvider` ya tenían registro en Spring. Los contextos, sellos, actores y embebidos de auditoría son valores de dominio. La ruta CLI de bootstrap construye su infraestructura local fuera del contexto Spring y conserva ese comportamiento.

`UserAuditConfigurationTest` carga las configuraciones reales y construye `TermsAcceptanceService` con repositorios Spring Data JPA reales, metadatos de Hibernate sin conexión JDBC y sin generación de esquema. Verifica que los adaptadores y el servicio comparten el mismo bean. No usa dobles para las dependencias ni necesita PostgreSQL.

El runner integral usa JUnit serial y un solo fork de Surefire, con reutilización del fork. El listener JUnit queda registrado como servicio en el classpath de pruebas. Ante un resultado fallido o abortado, cierra en la misma JVM la entrada a nuevos destinos. Ambas rutas del harness, V18 y staging V17, consultan el estado antes de preparar el destino o construir el contenedor. El supervisor externo también reconoce el marcador de parada y conserva sus controles previos. `EIntegralStopListenerTest` verifica que la entrada parte cerrada sin registro activo, que los éxitos permiten el siguiente arranque simulado y que tanto un fallo de aserción como un fallo real de carga del contexto Spring bloquean el siguiente arranque simulado en otra clase. El POM incorpora el launcher JUnit como dependencia de test.

**Verificación.** Maven Wrapper offline completó `test-compile` y 205 pruebas puras de 40 clases con cero fallos, errores u omisiones. El broker pasó 96 comprobaciones puras, incluida la detección de alteraciones en el registro del listener. Los scripts PowerShell parsearon y `git diff --check` pasó. La corrida integral queda pendiente de aprobación.

**Sobre E_INTEGRAL pendiente de aprobación.** ID `E01E-edcbf3d10e15464299a4`, SHA-256 `946dfa45f0146e32fdbe4cf18797a146ab8def351006343444851531e49eb63b`, run `e01e_d8a6e87272b940ac`. E01–E09, 152 destinos V18 y 10 V17 sintéticos nuevos. Vigencia desde el 19/12/2026 a las 15:02:49 hasta las 23:02:49, hora de Lima.

- Scope `C:\Users\HP\AppData\Local\Temp\identipat-e01e_d8a6e87272b940ac\scope.draft.json`. Custodia externa nueva con `approvals`, `digests`, `secrets`, `receipts` y `evidence`.
- Fixture `C:\Users\HP\AppData\Local\Temp\identipat-integral-fixture-ac47d0b87fe94071b2c098605239a2e0.json` con SHA-256 `f79bf81a92c315b3844eee6d057086dedf693dd46a1f942aaaaae81e9b184dab`.
- Docker `desktop-linux`, PostgreSQL 16 local con imagen `sha256:f1c3376c26f2609ab9f29f71f824103fe2fcd8ee0346485cb6122a4f93df6f94`, TLS verify-full y roles sintéticos D.4. Se verificó ausencia de publicaciones y listeners en 55433 y se completó y liberó un bind TCP exclusivo en `127.0.0.1:55433`.
- El sobre vincula la configuración auditada (`aa34f4f0be11398c08fbcd89cfc5fb8664c2192eeb0b4919e776250bfd24ea3b`), el listener (`c77d86c7fa44ea265546c6211b3de75a5ab631db0ade814545760d0dcf86a51e`), su registro (`922d85ec11a982985942355d43ce262aa9b14c41e6511f1a4567c721f731285f`) y el POM (`ec7b88802101a08c179f24a6af2552b3706eeb01b6f45d7aa554c373c705f1dc`). Los hashes del supervisor, runner y demás fuentes constan en el JSON del sobre.

Antes de la ejecución se requiere aprobación expresa del ID y SHA-256 y un nuevo preflight. Los históricos conservan su alcance independiente.

## 29. Corrida con auditoría registrada y bloqueo de destinos verificado

El 19/12/2026 se ejecutó el sobre aprobado `E01E-edcbf3d10e15464299a4` con SHA-256 `946dfa45f0146e32fdbe4cf18797a146ab8def351006343444851531e49eb63b`. El preflight confirmó vigencia, custodia nueva, fixture, inventario, hashes, PostgreSQL 16 local y enlace exclusivo a `127.0.0.1:55433`. El supervisor terminó con código 1 a las 15:07:12 Lima, dentro de la vigencia. No quedaron contenedores publicados ni listeners en 55433. El sobre y los destinos usados quedan consumidos.

Los cuatro destinos `admission_http_1`–`admission_http_4` completaron el aprovisionamiento y arrancaron el contexto Spring. Surefire acreditó **4/4 pruebas HTTP** sin errores, fallos de aserción u omitidos. `admission_service_1` también completó target, manifest, bootstrap, ACL, open y RuntimeGate desde el harness. Se conciliaron **15 recibos** y sus cadenas de observación, documento, digest, operación y OID. Los cinco arranques PostgreSQL registrados corresponden a los cinco destinos con cadena completa.

La primera prueba de `AnalysisAdmissionServiceIntegrationTest` falló al construir el contexto Spring. La clase reemplaza el bean `Clock` con `@MockBean`. Solo configura `instant()` después, mediante `@BeforeEach`. Al construir el bean de auditoría, el mock devuelve `null` para `getZone()`, lo que provoca el error antes de ese hook. La prueba pura de auditoría usa el reloj UTC real de producción y pasó. El bloqueo detectado en la integración está en el reloj simulado de la prueba.

El listener registró `E_INTEGRAL_STOP: FAILED`. Nueve entradas de error de clases posteriores contienen directamente `E integral destination gate closed`. Los otros errores de esas clases incluyen fallos derivados del límite de reintentos del contexto Spring. Surefire alcanzó a invocar clases posteriores, pero el harness bloqueó sus solicitudes antes de crear nuevos contenedores. Solo quedaron los cinco arranques y las quince emisiones descritas.

Se archivaron once XML frescos (127 casos, 4 éxitos, 123 errores, cero fallos de aserción u omitidos), los logs y la conciliación privada bajo `e01e_d8a6e87272b940ac`. SHA-256 de `integral-reconciliation.json` `6f80848a31bc2c4482b2fbafe68c6b57c1a955a29a9246495add129902660d65`. SHA-256 del XML HTTP `5ec33eb1cce3d8bc64007a491287253c526a251f50add9fb0a382d65f2f1e393` y del XML del servicio de admisión `28c94b7d15817230ba9d438067959e0f4111294e55864f426818cbc87f509aa7`.

F2-BD-01E permanece **PARCIAL**. La evidencia dinámica adicional cubre el arranque del contexto HTTP y cuatro casos de admisión, así como el cierre de destinos al fallar el siguiente contexto. Los demás criterios y el arranque mediante main requieren una corrida posterior. Los históricos permanecen en su alcance independiente.

## 30. Reloj UTC controlable para la integración de admisión

El responsable aprobó el registro de `AuditValuesFactory` y la parada de destinos tras el primer fallo. La evidencia de §29 permanece vigente: cuatro pruebas HTTP pasaron, cinco destinos completaron el aprovisionamiento y se conciliaron quince recibos. La última corrida falló al crear el contexto de admisión por servicio: el `@MockBean Clock` devolvía `null` en `getZone()` durante la construcción de la fábrica, antes del `BeforeEach`.

`AnalysisAdmissionServiceIntegrationTest` importa una configuración exclusiva de test con un `Clock` primario controlable. El reloj se crea en UTC con un instante válido. En cada `BeforeEach` se reemplaza su instante por el resultado de la consulta `databaseNow()` que ya usaba la prueba. Se mantiene el contexto nuevo por método y las referencias temporales del caso quedan ancladas al tiempo de PostgreSQL. Permanecen las consultas y reglas existentes de expiración, leases, TTL e idempotencia. La revisión de los demás usos de `Clock` encontró otro mock en `UserSecurityWebMvcTest`, una prueba MVC acotada que no carga la fábrica de auditoría. Esa prueba pasa y se conservó tal cual.

La regresión nueva usa la misma configuración de reloj y las configuraciones reales de tiempo y auditoría. Comprueba que Spring construye `AuditValuesFactory` antes de cualquier reset, que la zona es UTC y que dos resets consecutivos reemplazan el instante anterior. Maven Wrapper offline completó `test-compile` y 206 pruebas puras de 40 clases con cero fallos, errores u omisiones. El broker pasó 97 comprobaciones puras, incluida la detección de divergencia en el hash del reloj. El fail-fast integral y el aprovisionamiento aprobado permanecen intactos.

**Sobre E_INTEGRAL pendiente de aprobación.** ID `E01E-dd750a96e0d84b01af56`, SHA-256 `a067fcd710830cb4bde1604778e6787b10bc39ab97f20d5c9806d3a3ed248333`, run `e01e_a31e64aff05546d7`. E01–E09, 152 destinos V18 y 10 V17 sintéticos nuevos. Vigencia el 19/12/2026 de 15:38:52 a 23:38:52 Lima.

- Scope `C:\Users\HP\AppData\Local\Temp\identipat-e01e_a31e64aff05546d7\scope.draft.json`. La raíz externa nueva contiene `approvals`, `digests`, `secrets`, `receipts` y `evidence`.
- Fixture externo `C:\Users\HP\AppData\Local\Temp\identipat-integral-fixture-fdac8b976a044c869c3a28ff21814ab1.json` con los bytes aprobados, SHA-256 `f79bf81a92c315b3844eee6d057086dedf693dd46a1f942aaaaae81e9b184dab`.
- Docker `desktop-linux`, PostgreSQL 16 local con imagen `sha256:f1c3376c26f2609ab9f29f71f824103fe2fcd8ee0346485cb6122a4f93df6f94`, TLS verify-full y roles D.4. Sin listeners ni contenedores publicados en 55433. Se comprobó y liberó el enlace TCP exclusivo en `127.0.0.1:55433`.
- El scope vincula el reloj de test (`93f66677a351a72bf17a764a5e1b91da112e7d366fa892e8c61cdd9631c3cf97`), la integración de admisión (`40687041da60e6857b06842bda93acda2e306f3f251fd2afe7addb84e00bd9f9`) y el núcleo del broker (`8e3d4a50d49eb8707764bcc0ad2a334d6f79d7aa264fd2f0925bd8bc1754a886`). Los demás hashes verificados constan en el JSON del sobre.

La ejecución integral requiere aprobación expresa del ID y SHA-256 y un nuevo preflight. Los históricos conservan su alcance independiente.

## 31. Corrida con reloj UTC de prueba y parada en admisión por servicio

El 19/12/2026 se ejecutó el sobre aprobado `E01E-dd750a96e0d84b01af56` con SHA-256 `a067fcd710830cb4bde1604778e6787b10bc39ab97f20d5c9806d3a3ed248333`. El preflight confirmó vigencia, hashes de herramientas, fuentes, reloj y fixture, custodia nueva, inventario de 152 V18 y 10 V17, Docker local `desktop-linux`, la imagen PostgreSQL 16 aprobada y enlace exclusivo en `127.0.0.1:55433`. El supervisor terminó con código 1 a las 16:02:37 Lima, dentro de la vigencia. Al cierre se comprobaron cero publicaciones Docker y cero listeners en 55433. El sobre queda consumido.

Se conciliaron **15 recibos** de cinco cadenas V18 completas, `admission_http_1`–`admission_http_4` y `admission_service_1`, con observaciones, documentos, digests y vínculos de operación y OID. Las cuatro pruebas HTTP pasaron. El reloj UTC permitió cargar el contexto de admisión por servicio y alcanzar el cuerpo del primer test, `confirmUsesDatabaseTimeAfterWaitingForAdvisoryLock`. El fallo ocurrió al ejecutar `reserve`, antes del escenario de espera y expiración: el test construye el acceso con `AnalysisAccessContext.admin(user)`, variante que deja `auditContext` nulo. El servicio exige `requireAuditContext()` y rechazó correctamente el acceso con `Verified analysis audit context is required`. Esta es una discrepancia del fixture de acceso de la prueba directa. No se modificó la guarda de auditoría ni se reintentó la corrida.

JUnit emitió `E_INTEGRAL_STOP: FAILED`. Los logs contienen cinco arranques PostgreSQL, correspondientes a las cinco cadenas conciliadas. Las clases invocadas después registraron 25 errores con la guarda de destinos cerrada directamente y otros errores derivados de carga de contexto. El supervisor detuvo Maven y el broker. Se archivaron 18 XML frescos con 156 casos, 5 éxitos, 151 errores, cero fallos de aserción y cero omitidos. Cuatro éxitos corresponden a admisión HTTP y el quinto al caso negativo de main sin autorización, que no requiere destino.

| Requisito | Resultado observado |
|---|---|
| E01 | Parcial. V1–V18 y apertura acreditadas en cinco destinos. La clase de contrato físico quedó bloqueada antes de su destino. |
| E02 | Pendiente. Los diez casos V17 quedaron bloqueados por la guarda. |
| E03 | Parcial. Bootstrap y cotejo del contenido aceptados en las cinco cadenas. Los casos negativos del contrato no se ejecutaron con destino. |
| E04 | Parcial. Se completaron cinco preparaciones ACL y aperturas controladas. Queda pendiente la matriz de negativos del contrato. |
| E05 | Parcial. RuntimeGate en el harness y caso de main sin autorización conformes. El main positivo quedó bloqueado antes de provisionar. |
| E06 | Parcial. Evidencia de los flujos HTTP ejecutados. La matriz completa de escritores y actores queda pendiente. |
| E07 | Parcial. Cuatro pruebas de admisión HTTP pasaron. Los flujos completos por modalidad quedaron pendientes. |
| E08 | Pendiente. El primer caso de admisión por servicio llegó al método pero falló antes de verificar el tiempo PostgreSQL bajo el lock. Idempotencia y demás casos quedaron bloqueados. |
| E09 | Pendiente. Las pruebas de consultas no iniciaron destinos y los históricos conservan su alcance independiente. |

La custodia de `e01e_a31e64aff05546d7` conserva todos los XML frescos, los logs y `integral-reconciliation.json` con SHA-256 `157faa2880dd51f181b55f8f1c0b5aaa736914a56902471a46f195ace19abdbe`. SHA-256 del XML HTTP `d2f24d8e122390e4682fdd89efa77abb22dbc0ac8ac8e945525a69e0f22d5941`, del XML de admisión por servicio `de476fdeb91015d6c7b4cb94ccfeec00d9ffaa5155f7ba29b50e16e91f4715ba` y del XML de main negativo `5e9aa7c926903d5c585a52df6c190952515bf2449510bb93c1479932708fb535`.

F2-BD-01E permanece **PARCIAL**. V1–V18, la configuración Flyway y las guardas D.4 se preservaron durante la ejecución.

## 32. Revisión transversal de auditoría de las 21 clases E01–E09

La revisión siguió el selector de `e-maven-combined.ps1`. Se cotejaron las llamadas directas a servicios con sus validaciones de actor, los recorridos HTTP con sus resolutores de identidad, y las escrituras de preparación con los sellos de inserción y actualización. También se revisaron `EV18Fixtures`, `EIsolatedDatabase`, el reloj de admisión, la configuración Spring de auditoría y los dobles de proveedores. Los cambios se limitaron a contextos de prueba incompletos y al diagnóstico del negativo de imagen. La evidencia dinámica de §31 permanece separada.

| Clase revisada | Hallazgo y verificación estática | Corrección |
|---|---|---|
| `EProvisioningContractIT` | Bootstrap, ACL y negativos de sello de inserción faltante y actualización parcial. Esas escrituras incompletas prueban el rechazo. | Se conservan los negativos. |
| `EPreV18GuardIT` | Manipulaciones intencionales de semillas, catálogo e historial en V17; no representan escritores runtime de V18. | Sin cambios. |
| `EMainGateIT` | Arranque real con destino abierto mediante el harness, sin invocación directa de un escritor. | Sin cambios. |
| `EMainGateNegativeIT` | Ausencia de autorización intencional antes del arranque. | Se conserva el negativo. |
| `IdentipatIaApplicationTests` | Registro directo con `AuditContext.registration`; fixture de unicidad con sello `REG`. | Sin cambios. |
| `StandardSessionIntegrationTest` | Sesión histórica `PRE`, actualización de expiración con actor de proceso, y cambios ADMIN con ID y sello. HTTP resuelve la identidad de los casos funcionales. | Sin cambios. |
| `UserListingIntegrationTest` | Consultas de listado y duplicados históricos con fixtures de inserción sellados. | Sin cambios. |
| `PersistentConsentIntegrationTest` | Aceptación concurrente directa con actor `STD` del usuario. Registro y flujos HTTP conservan sus orígenes. El negativo SQL conserva su condición. | Sin cambios. |
| `GuidanceIntegrationTest` | Creación y activación directas con el ADMIN autenticado. Fixtures de análisis y resultado llevan sello y actor de proceso para transiciones. | Sin cambios. |
| `GuidanceViewIntegrationTest` | Identidad STANDARD llega por HTTP; fixtures de análisis llevan actor del usuario. Escrituras ADMIN directas con ID concordante. | Sin cambios. |
| `ReportingIntegrationTest` | Avisos directos con actor del ADMIN autenticado y snapshots con actor de proceso. Negativos de datos históricos aislados. | Sin cambios. |
| `OperationalAnalysisQueryIntegrationTest` | Lecturas de consulta con fixtures fechados y sellados. Ajustes de usuarios y análisis con sello de actualización. | Sin cambios. |
| `OperationalAnalysisDatasetIntegrationTest` | Lecturas del dataset con fixtures fechados y sellados, incluidos usuarios, aceptación y contexto. | Sin cambios. |
| `TextAnalysisIntegrationTest` | Identidad HTTP, tripletas SQL y fixtures sellados; el spy de snapshot conserva el argumento AuditContext. Negativos de FK y contexto de acceso intencionales. | Sin cambios. |
| `PdfAnalysisIntegrationTest` | Identidad HTTP y tripletas completas en SQL de reintento y retención. Proveedor y preprocesador son dobles, sin reemplazar la auditoría. | Sin cambios. |
| `AudioAnalysisIntegrationTest` | Identidad HTTP, usuarios sellados y dobles de proveedor/preprocesamiento. Sin llamadas directas a un escritor auditado. | Sin cambios. |
| `ImageAnalysisIntegrationTest` | El rollback llamaba directamente a create con ADMIN incompleto; podía pasar por un error de auditoría previo a la inserción. | Actor del ADMIN del caso y exigencia de la restricción PostgreSQL `CK_DOC_IMG_03` antes de comprobar rollback. |
| `ImageAnalysisDisabledIntegrationTest` | Identidad ADMIN por HTTP. La línea base de análisis y entrada contiene tripletas de inserción. | Sin cambios. |
| `AnalysisAdmissionHttpIntegrationTest` | La identidad se construye por HTTP. Fixtures de usuarios sellados y cuatro pruebas verdes en §31. | Sin cambios. |
| `AnalysisAdmissionServiceIntegrationTest` | Accesos ADMIN directos y helper STANDARD omitían la auditoría obligatoria en reserve/confirm/release. | Ambos contextos usan el ID del usuario del caso y loopback explícito mediante `EV18Fixtures`. Se preserva el reloj UTC de test. |
| `AnalysisIdempotencyServiceIntegrationTest` | Claims/replays ADMIN y STANDARD con claves válidas carecían de actor. El caso de formato de clave inválido termina antes de exigir auditoría. | Actor en los caminos con clave válida. Se conserva el caso negativo que comprueba el rechazo previo al acceso auditado. |

Los helpers nuevos de `EV18Fixtures` llaman a `AuditContext.admin/standard` con el ID del usuario sintético específico, conservan la sesión del caso y entregan el contexto al constructor aprobado de `AnalysisAccessContext`. Los helpers de sellado y las escrituras históricas de preparación conservaron sus actores y tripletas. La nueva regresión pura comprueba los actores de ambos modos y el rechazo de contextos ausentes o con un actor de otro usuario.

Maven Wrapper offline completó `test-compile` y **207 pruebas puras de 40 clases**, sin fallos, errores ni omitidos. El broker pasó **98 comprobaciones puras**. Los scripts PowerShell parsearon y `git diff --check` pasó. La revisión y compilación no acreditan una nueva ejecución dinámica. V1–V18, Flyway, D.4, producción y fail-fast integral permanecen intactos.

**Sobre E_INTEGRAL pendiente de aprobación.** ID `E01E-2acfb7fa71e94e87a501`, SHA-256 `417ff263eb1fd3e05e30724d711dc49ad4b48925910676cbf56614f976762067`, run `e01e_7325e6b7d5f5475c`. E01–E09 con 152 destinos V18 y 10 V17 sintéticos nuevos. Vigencia desde el 19/12/2026 a las 16:10:04 hasta el 20/12/2026 a las 00:10:04, hora de Lima.

- Scope `C:\Users\HP\AppData\Local\Temp\identipat-e01e_7325e6b7d5f5475c\scope.draft.json`. Custodia nueva con `approvals`, `digests`, `secrets`, `receipts` y `evidence`.
- Fixture externo `C:\Users\HP\AppData\Local\Temp\identipat-integral-fixture-215c1bd89a5c4940b5571bd64f486b24.json` con los bytes aprobados, SHA-256 `f79bf81a92c315b3844eee6d057086dedf693dd46a1f942aaaaae81e9b184dab`.
- Docker `desktop-linux`, PostgreSQL 16 local con imagen `sha256:f1c3376c26f2609ab9f29f71f824103fe2fcd8ee0346485cb6122a4f93df6f94`, TLS verify-full y roles sintéticos D.4. Se verificó que 55433 estaba libre y se comprobó un enlace TCP exclusivo en `127.0.0.1:55433`.
- Se verificaron los hashes de las tres integraciones corregidas y de `EV18Fixtures`. El hash del fixture de auditoría en el sobre es `fadc619ce124701295c8341354ff9f8bd658996ba3f0a484817f85a48d39f59f`. Antes de iniciar E se requiere aprobación expresa del ID y el SHA-256 y un nuevo preflight. Los históricos mantienen su ámbito independiente.

## 33. Corrida con contextos auditados y parada durante el arranque de PostgreSQL

El 19/12/2026 se ejecutó el sobre aprobado `E01E-2acfb7fa71e94e87a501` con SHA-256 `417ff263eb1fd3e05e30724d711dc49ad4b48925910676cbf56614f976762067`. El preflight verificó vigencia, hashes del fixture, código, herramientas y pruebas corregidas, custodia nueva, inventario de 152 V18 y 10 V17, Docker `desktop-linux`, imagen PostgreSQL 16 y enlace exclusivo en `127.0.0.1:55433`. El supervisor terminó con código 1 a las 16:36:41 Lima, dentro de la vigencia. Al cierre se observaron cero listeners y cero publicaciones Docker en 55433. El sobre queda consumido.

Se conciliaron **114 recibos** con sus observaciones, documentos, digests y vínculos de operación y OID. Las **38 cadenas V18 completas** corresponden a 4 destinos de admisión HTTP, 12 de admisión por servicio y 22 de AUDIO. Hubo 39 arranques registrados por Testcontainers. El último contenedor alcanzó la espera TCP del harness, pero la primera conexión JDBC de mantenimiento falló con `FATAL: the database system is starting up` en `EIsolatedDatabase.open`, antes de emitir target. El caso era `mapsControlledTranscriptionErrorsWithoutPersisting[3]`. El harness espera el puerto con `Wait.forListeningPort`; en este intento esa señal llegó antes de que el servidor aceptara la sesión JDBC. La evidencia no identifica por qué el servidor tardó más en quedar disponible. No se reintentó el destino.

JUnit emitió `E_INTEGRAL_STOP: FAILED`. Las clases invocadas después tuvieron solicitudes bloqueadas por la guarda, con errores derivados de carga de contexto. No se registraron arranques posteriores al que falló ni nuevos recibos. Se archivaron cinco XML frescos con **55 casos, 38 éxitos, 17 errores**, cero fallos de aserción y cero omitidos.

| Clase con XML fresco | Resultado | SHA-256 del XML |
|---|---|---|
| `AnalysisAdmissionHttpIntegrationTest` | 4/4 pasaron | `13d09de70ee847034c10360e0cc0bae7ccefd40534c0d85f4300c0059bd34ca5` |
| `AnalysisAdmissionServiceIntegrationTest` | 12/12 pasaron, incluido el caso temporal bajo lock | `5711452848658492011f89df8f15fac6690c05c2f1ceeb38186554f7be9ebfd6` |
| `AudioAnalysisIntegrationTest` | 22/27 pasaron. Cinco errores de inicialización y efectos derivados | `9833a2c4e0d841620258f086cef797177804e39d67796a4987ca4f4e314c9cfc` |
| `ImageAnalysisDisabledIntegrationTest` | 1 error de guarda antes del destino | `6f7a5426f2e9e939f7297c8185c39b6511daa234a20665cb1ec36c147e8a03a4` |
| `ImageAnalysisIntegrationTest` | 11 errores de contexto tras el cierre de destinos | `726aecbc6d618f8d1f50d29b0b2bc3baa9a07110d394086aa508a4441311a8af` |

| Criterio de aceptación | Estado y alcance acreditado |
|---|---|
| E-V01 | Preflight, inventario y baseline local verificados. |
| E-V02 | Aprobación y guarda operativas. Conciliados 114 de los 466 recibos previstos. |
| E-V03 / E01 | Parcial. Migración y apertura en 38 destinos. La clase de contrato físico quedó pendiente. |
| E-V04 / E02 | Pendiente. Cero destinos V17 iniciados. |
| E-V05 / E03 | Parcial. Bootstrap y cotejo exacto del fixture en los 38 destinos. Restan los negativos de contrato. |
| E-V06 / E04 | Parcial. Preparación ACL y apertura controlada en los 38 destinos. Restan los negativos de la matriz ACL. |
| E-V07 / E05 | Parcial. RuntimeGate del harness y arranques Spring de destinos ejecutados. El caso main positivo queda pendiente. |
| E-V08 / E06 | Parcial. Evidencia de los flujos HTTP y AUDIO ejecutados. Resta la cobertura completa de escritores, sesiones y actores. |
| E-V09 / E07 | Parcial. 22 casos AUDIO y cuatro casos HTTP de admisión pasaron. Quedan pendientes los demás casos AUDIO y la cobertura completa de TEXT, PDF e IMAGE. |
| E-V10 / E08 | Parcial. Doce casos de admisión por servicio pasaron, incluido el caso de tiempo PostgreSQL al esperar el lock. Idempotencia y demás casos quedan pendientes. |
| E-V11 / E09 | Pendiente. Consultas y retención sin nuevas pruebas aprobadas. Los históricos siguen bajo alcance independiente. |
| E-V12 | Parcial. Evidencia de XML y recibos preservada. Quedan pendientes el resto de métodos y la conciliación integral. |

La custodia privada de `e01e_7325e6b7d5f5475c` conserva observaciones, recibos, XML y logs. SHA-256 de `integral-reconciliation.json`: `504b54b5c4a59626349a5563adbb7034688ac0770e389b6f90134660a8419fdc`. La evidencia acredita dinámicamente los contextos auditados de admisión por servicio. La fase F2-BD-01E permanece **PARCIAL**. V1–V18, la configuración Flyway y D.4 permanecen intactas.

## 34. Disponibilidad JDBC inicial de PostgreSQL

El resultado aprobado de §33 conserva sus 38 pruebas exitosas, 38 cadenas V18 con open y 114 recibos conciliados. El siguiente destino AUDIO falló en la primera conexión de mantenimiento, antes de target. El XML archivado registra `org.postgresql.util.PSQLException: FATAL: the database system is starting up` en `ConnectionFactoryImpl.doAuthentication`. El XML no incluye el código numérico. El postmaster de PostgreSQL 16 asigna ese mensaje a `CAC_STARTUP` y `ERRCODE_CANNOT_CONNECT_NOW`, SQLSTATE `57P03`. La espera anterior de Testcontainers era `Wait.forListeningPort()` con hasta dos minutos. El puerto disponible precedió a la aceptación de sesiones JDBC. [Código del postmaster PostgreSQL 16](https://github.com/postgres/postgres/blob/REL_16_STABLE/src/backend/postmaster/postmaster.c#L2197-L2229) · [Tabla de SQLSTATE](https://www.postgresql.org/docs/16/errcodes-appendix.html).

`EIsolatedDatabase.startMaintenance` concentra el único arranque de contenedor PostgreSQL del alcance integral. Tanto `open` para V18 como `stageV17` para E02 llaman a esa ruta. Testcontainers abre el puerto con un solo intento de arranque. Después de comprobar host/puerto y copiar el certificado del contenedor, el harness espera el primer login JDBC al `postgres` de mantenimiento con el rol de control y `sslmode=verify-full`. El plazo monotónico para el login es de 20 segundos. Cada intento tiene un timeout de login de hasta 2 segundos, limitado por el tiempo restante. La pausa de hasta 200 ms se aplica solo después de una respuesta de arranque y nunca antes del primer intento.

`EPostgresReadiness` reintenta exclusivamente `PSQLException` con SQLSTATE `57P03` y el mensaje de servidor de `CAC_STARTUP`. El mismo código con mensajes de apagado o recuperación, errores de credenciales, TLS y otros estados se propagan de inmediato. Al vencer el plazo se descarta incluso un login que terminó tarde. El fail-fast se comprueba antes de arrancar el contenedor y antes de cada intento JDBC. Una vez aceptado el login se lee y verifica una sola vez la identidad, en esa misma sesión TLS. El acceso inicial de lectura sigue ocurriendo bajo el sobre aprobado para producir la observación. Las mutaciones y el aprovisionamiento siguen sujetos a target y las fases D.4 correspondientes. La espera no reintenta migraciones, bootstrap ni apertura y no reutiliza destinos o sobres consumidos.

Se ejecutaron seis pruebas puras de disponibilidad: inmediata, arranque transitorio seguido de disponibilidad, agotamiento del plazo, rechazo de errores no transitorios, cierre de un login tardío y bloqueo del siguiente intento al cerrarse fail-fast. Maven Wrapper offline completó `test-compile` y **213 pruebas puras de 41 clases**, sin fallos, errores ni omitidos. El broker pasó **99 comprobaciones puras**, incluido el rechazo de un hash de readiness alterado. Los scripts PowerShell parsearon y `git diff --check` pasó. La validación dinámica sigue pendiente. Se preservaron V1–V18, Flyway, las reglas funcionales y D.4.

**Sobre E_INTEGRAL pendiente de aprobación.** ID `E01E-afc7acc4ca5b48aeaa69`, SHA-256 `77201210451c71df0b8dc21948baebaa022cf6f2d44db767b91b9ad368183b5d`, run `e01e_61f1e06f41884712`. E01–E09 con 152 destinos V18 y 10 V17 sintéticos nuevos. Vigencia desde el 19/12/2026 a las 16:49:43 hasta el 20/12/2026 a las 00:49:43, hora de Lima.

- Scope `C:\Users\HP\AppData\Local\Temp\identipat-e01e_61f1e06f41884712\scope.draft.json`. Custodia externa nueva de aprobaciones, digests, secretos, recibos y evidencia.
- Fixture externo `C:\Users\HP\AppData\Local\Temp\identipat-integral-fixture-6e34fe3ec55c4cf1bafbf8a00b4c6f0a.json` con SHA-256 `f79bf81a92c315b3844eee6d057086dedf693dd46a1f942aaaaae81e9b184dab`.
- Docker `desktop-linux`, PostgreSQL 16 local con imagen `sha256:f1c3376c26f2609ab9f29f71f824103fe2fcd8ee0346485cb6122a4f93df6f94`, TLS verify-full y roles D.4. Se verificó el puerto libre y un enlace exclusivo en `127.0.0.1:55433`.
- SHA-256 de `EPostgresReadiness` `76e5e686b93f721b65c5263815c04edc57e3b07943d4d877c8d5009421a3e7fb` y de `EIsolatedDatabase` `e385ce0f645b47e9abc8f62452f5c9503a5954621d3dfbd872fbdc8ccb76a9e3`. Los demás hashes verificados constan en el JSON. La ejecución requiere aprobación expresa y un nuevo preflight. Los históricos conservan su alcance independiente.

## 35. Resultado del sobre E_INTEGRAL con readiness JDBC

El sobre `E01E-afc7acc4ca5b48aeaa69`, SHA-256 `77201210451c71df0b8dc21948baebaa022cf6f2d44db767b91b9ad368183b5d`, se ejecutó una vez el 19/12/2026 entre las 16:54:19 y las 17:30:18, hora de Lima. El preflight verificó vigencia, inventario de 152 destinos V18 y 10 V17 nuevos, hashes de herramientas y fuentes autorizadas, fixture, identidad Docker Desktop `desktop-linux` e imagen PostgreSQL 16, custodia nueva y enlace exclusivo en `127.0.0.1:55433`. El supervisor terminó con código 1 antes del vencimiento y registró `Surefire failure detected; broker stopped`.

Se iniciaron **74 contenedores**, todos V18. Los 74 destinos completaron target, V1–V18, manifest, bootstrap, ACL, open y habilitación controlada de CONNECT a través del harness. Se conciliaron **222 recibos** (74 de cada clase: target, manifest y open), con documentos, digests, observaciones y vínculo con contenedor y OID. Tras el primer fallo de prueba se cerró la guarda de destinos (`E_INTEGRAL_STOP: FAILED`). No hubo más arranques ni recibos. Al cierre no quedaban publicaciones de Docker ni listeners en el puerto aprobado. El sobre quedó consumido.

La observación de readiness cubrió los 74 contenedores con recibo target. Se registraron 148 mensajes de servidor listo y cero rechazos de arranque coincidentes con `57P03` / `CAC_STARTUP`. Las 27 pruebas de AUDIO pasaron, incluido `mapsControlledTranscriptionErrorsWithoutPersisting[3]`, que había fallado antes de target en §33. El harness aprobado carece de telemetría por intento JDBC. La observación por muestreo no permite contar intentos de JVM ni medir su duración. No hubo reintentos observados a los que asignar duración. El registro conserva únicamente eventos, marcas UTC y referencias a contenedores sintéticos.

El primer fallo inesperado fue `AnalysisIdempotencyServiceIntegrationTest.purgeNeverDeletesAnInProgressClaimWhoseLeaseIsStillValid`. El `UPDATE` de preparación fija `DT_FECHA_EXPIRACION` una hora antes del reloj del servidor para una fila recién creada. PostgreSQL rechazó la escritura con una `PSQLException` por violación del CHECK `CK_IDEMPOTENCIA_ANALISIS_05`, envuelta por Spring en `DataIntegrityViolationException`. V11 exige `expires_at > created_at` y V18 conserva esa regla como `DT_FECHA_EXPIRACION > DT_FECHA_INS`. El helper suspende temporalmente el CHECK de retención del lease para ese caso, pero la regla de creación y expiración sigue aplicándose. El fallo se produjo al preparar el fixture, antes de comprobar la purga. Los otros 59 errores archivados corresponden al cierre de la guarda y a errores de contexto derivados.

| XML Surefire fresco | Éxitos | Errores |
|---|---:|---:|
| `AnalysisAdmissionHttpIntegrationTest` | 4 | 0 |
| `AnalysisAdmissionServiceIntegrationTest` | 12 | 0 |
| `AudioAnalysisIntegrationTest` | 27 | 0 |
| `ImageAnalysisDisabledIntegrationTest` | 1 | 0 |
| `ImageAnalysisIntegrationTest` | 11 | 0 |
| `PdfAnalysisIntegrationTest` | 15 | 0 |
| `AnalysisIdempotencyServiceIntegrationTest` | 3 | 8 |
| `TextAnalysisIntegrationTest` | 0 | 23 |
| `GuidanceIntegrationTest` | 0 | 7 |
| `GuidanceViewIntegrationTest` | 0 | 9 |
| `IdentipatIaApplicationTests` | 0 | 7 |
| `PersistentConsentIntegrationTest` | 0 | 5 |
| `EMainGateIT` | 0 | 1 |
| **Total** | **73** | **60** |

Los 13 XML frescos suman 133 casos, con cero fallos de aserción y cero omitidos. La custodia de `e01e_61f1e06f41884712` vincula cada XML a su SHA-256 en `integral-reconciliation.json` (`1428b5126fb561caccfc2f8beff4790652e413bdb9bc275b4d0206a0dbec4a92`). `readiness-reconciliation.json` tiene SHA-256 `7fcc9b607c54583c9cdf3a669e77f15afbf08978340d09b6d8b61a1890627863`. Se conservan aparte los resultados de §33.

| Criterio de aceptación | Estado y alcance acreditado |
|---|---|
| E-V01 | Conforme para esta corrida. Preflight, entorno, línea base y alcance verificados. |
| E-V02 | Guarda y aprobaciones operativas. 222 de 466 recibos previstos conciliados. |
| E-V03 / E01 | Parcial. Cadena V1–V18 y apertura en 74 destinos. Pendiente el contrato físico completo. |
| E-V04 / E02 | Pendiente. Cero destinos V17 iniciados. |
| E-V05 / E03 | Parcial. Bootstrap y cotejo del fixture en los 74 destinos. Pendientes negativos de contrato. |
| E-V06 / E04 | Parcial. ACL y apertura controlada en los 74 destinos. Pendientes negativos de matriz ACL. |
| E-V07 / E05 | Parcial. RuntimeGate del harness en los destinos abiertos. El main positivo quedó bloqueado. Sin XML fresco del main negativo. |
| E-V08 / E06 | Parcial. Casos ejecutados de admisión y modalidades acreditan flujos auditados. Pendientes cobertura completa de escritores, guía, sesiones y legal. |
| E-V09 / E07 | Parcial. AUDIO, IMAGE, IMAGE deshabilitada y PDF pasaron todas sus pruebas. TEXT quedó bloqueado. |
| E-V10 / E08 | Parcial. Doce casos de admisión por servicio y tres de idempotencia pasaron. Purga con lease vigente bloqueó la corrida. Pendientes casos de TEXT, idempotencia y concurrencia restantes. |
| E-V11 / E09 | Parcial. Los casos de retención de PDF e IMAGE pasaron. Pendientes contrato físico, legal y consultas operativas. Los históricos conservan su alcance independiente. |
| E-V12 | Parcial. XML y recibos frescos preservados. Queda pendiente la cobertura y conciliación del inventario completo. |

F2-BD-01E queda **PARCIAL**. Esta corrida no modificó las migraciones, Flyway ni las guardas D.4. El fixture de la prueba de purga requiere una corrección antes de solicitar otro sobre para una nueva corrida.

## 36. Cronología del fixture de purga de idempotencia

Se preserva la evidencia de §35 del sobre consumido `E01E-afc7acc4ca5b48aeaa69` con 73 pruebas exitosas, 74 destinos V18 con open y 222 recibos conciliados. La corrida se detuvo al preparar el caso `purgeNeverDeletesAnInProgressClaimWhoseLeaseIsStillValid`, cuando PostgreSQL aplicó `CK_IDEMPOTENCIA_ANALISIS_05`.

En `AnalysisIdempotencyServiceIntegrationTest`, una lectura de `clock_timestamp()` proporciona la referencia para el fixture. La creación queda dos horas antes, la caducidad de retención una hora antes, el lease una hora después y el último cambio y sello UPD en el instante de referencia. La prueba exige que la escritura afecte exactamente a la fila esperada. Antes de llamar a `claimOrReplay`, relee esa fila, coteja los tiempos escritos con el reloj de PostgreSQL y verifica el estado `IN_PROGRESS`, el token, los campos de estado y la tripleta UPD. Después confirma que la misma fila permanece `IN_PROGRESS`, con el mismo token y el lease vigente.

La excepción de escenario es únicamente `CK_IDEMPOTENCIA_ANALISIS_07`, porque la combinación de retención vencida y lease vivo es precisamente el estado que la regla ordinaria impide y que la prueba de defensa de la purga necesita construir. `EV18Fixtures` usa la conexión migradora del destino sintético, verifica identidad, rol y OID y ejecuta el DDL sobre ese destino. Solo este método invoca el helper. En `finally` se normaliza exclusivamente la fila del escenario, con tripleta UPD completa, y se restablece el CHECK exacto. `CK_IDEMPOTENCIA_ANALISIS_05`, las restricciones de estado y auditoría, y todas las demás guardas siguen aplicándose. El destino está aislado por método, con ejecución serial y cierre del contenedor.

| Clase del alcance | Revisión temporal |
|---|---|
| `AnalysisAdmissionHttpIntegrationTest` | Contención HTTP sincronizada con latches; reservas y tiempos generados por el servicio. |
| `AnalysisAdmissionServiceIntegrationTest` | Ventanas, TTL, expiración y concurrencia. Las reservas retrodatadas mantienen expiración posterior a reserva. Reloj de test UTC y casos de hora PostgreSQL conservados. |
| `AnalysisIdempotencyServiceIntegrationTest` | Corregido el fixture de purga. Recuperación y reclaim fuerzan el vencimiento del lease, sin adelantar la expiración de retención respecto de la creación. El negativo del CHECK 07 permanece. |
| `AudioAnalysisIntegrationTest` | Reservas, admisión y flujo del worker sin fixture de caducidad que pueda invertir una desigualdad exigida. |
| `ImageAnalysisDisabledIntegrationTest` | Camino de rechazo previo a escrituras. |
| `ImageAnalysisIntegrationTest` | Lease con propietario y vencimiento emparejados. Los fixtures de retención fuerzan el umbral de `DT_ULTIMO_CAMBIO` para distinguir pendiente y terminal. |
| `PdfAnalysisIntegrationTest` | El retry fuerza únicamente `DT_PROXIMO_INTENTO`. Los fixtures de retención separan estado terminal y pendiente mediante `DT_ULTIMO_CAMBIO`; los campos de estado y auditoría requeridos siguen presentes. |
| `TextAnalysisIntegrationTest` | Expiración de sesión posterior a creación, leases con propietario, reclamación concurrente y fallo con tiempo de espera acotado. |
| `GuidanceIntegrationTest` | Activación, retiro y creación concurrente; sello UPD completo en la escritura directa de retiro. |
| `GuidanceViewIntegrationTest` | Carrera de primera vista sincronizada; los fixtures de análisis y resultado conservan sus sellos. |
| `PersistentConsentIntegrationTest` | Periodo efectivo y aceptación idempotente con latches; concurrencia sin cambiar artificialmente caducidades. |
| `StandardSessionIntegrationTest` | TTL y límite absoluto. El caso vencido mantiene creación anterior a expiración, y expiración dentro del límite absoluto. |
| `ReportingIntegrationTest` | Fechas de análisis, resultados y contexto histórico; activaciones concurrentes con tiempos del servicio. |
| `OperationalAnalysisQueryIntegrationTest` | Fechas fijas de corte y orden, estados terminales y sesiones con vencimientos escalonados. |
| `OperationalAnalysisDatasetIntegrationTest` | Rangos de reporte, fechas de estados y sesiones con creación anterior a vencimientos. |
| `UserListingIntegrationTest` | Fechas fijas para ordenamiento y filtros. |
| `IdentipatIaApplicationTests` | Arranque, catálogo e historia; sin fixture de retención o lease. |
| `EProvisioningContractIT` | Los negativos de auditoría incompleta son intencionales y se preservaron. |
| `EPreV18GuardIT` | El timeout de DDL es deliberado para rollback tardío de V18; pertenece al escenario V17 y no altera ventanas funcionales. |
| `EMainGateIT` | Verificación de arranque con autorización; sin fixture temporal de negocio. |
| `EMainGateNegativeIT` | Rechazo de arranque por falta de autorización; sin fixture temporal de negocio. |

La revisión cruzó el selector `e-maven-combined.ps1`, los helpers `EV18Fixtures` y `AdmissionTestClockConfiguration`, los predicados de servicio y las firmas físicas de V18. Los ajustes sintéticos de cortes para retención y leases se conservaron donde no se verificó una infracción de las restricciones aplicables ni del objetivo del caso. Solo se modificaron el escenario de purga y su regresión pura de cronología. V1–V18, Flyway, D.4 y fail-fast quedan intactos.

Maven Wrapper offline completó `test-compile` y **216 pruebas puras en 42 clases**, sin fallos, errores ni omisiones. Tres pruebas nuevas cubren la cronología válida, creación posterior o igual a expiración, retención sin vencer, lease vencido y sellos de actualización inconsistentes. El broker pasó **99 comprobaciones puras** y se validó la sintaxis de 13 scripts PowerShell. SHA-256 del log local `backend/target/e-purge-maven-verification.log` `efaa07cb814c56f71097b6b8a2f84a022defc0cabcb24c9dcb8be435691ce802`. La ejecución dinámica del caso corregido queda pendiente.

**Sobre E_INTEGRAL pendiente de aprobación.** ID `E01E-7adabc96ff9642a781f1`, SHA-256 `fca083e6d05436b6d6c196d9282e757270689d51ef0d4d33a61e213db14968b1`, run `e01e_45003dde2a7e4e28`. Alcance E01–E09 de 152 destinos V18 y 10 V17 sintéticos nuevos. Vigencia desde el 19/12/2026 a las 17:41:18 hasta el 20/12/2026 a la 01:41:18, hora de Lima.

- Scope `C:\Users\HP\AppData\Local\Temp\identipat-e01e_45003dde2a7e4e28\scope.draft.json` y raíces externas nuevas para aprobaciones, digests, secretos, recibos y evidencia.
- Fixture externo nuevo `C:\Users\HP\AppData\Local\Temp\identipat-integral-fixture-e67c1cfaf38e49509fd45709d5eee9be.json` con los mismos bytes del fixture institucional sintético aprobado. SHA-256 `f79bf81a92c315b3844eee6d057086dedf693dd46a1f942aaaaae81e9b184dab`.
- Docker `desktop-linux`, imagen PostgreSQL 16 local `sha256:f1c3376c26f2609ab9f29f71f824103fe2fcd8ee0346485cb6122a4f93df6f94`, TLS verify-full y roles D.4. El puerto `127.0.0.1:55433` estaba libre y pasó la comprobación de enlace exclusivo del host. Se consultó Docker sin iniciar contenedores.
- SHA-256 de `AnalysisIdempotencyServiceIntegrationTest` `6f6b4ce2f1527ab14e64e2c5e88acec4b5a24e906e7119c2ed526dbc25701606`. El broker verificó los hashes vinculados y, frente al sobre consumido, solo cambió el hash de esta prueba de integración. Se requiere aprobación expresa del nuevo ID y SHA-256 antes de la corrida. Los históricos mantienen su alcance independiente.

## 37. Resultado del sobre integral con el fixture de purga corregido

El sobre `E01E-7adabc96ff9642a781f1`, SHA-256 `fca083e6d05436b6d6c196d9282e757270689d51ef0d4d33a61e213db14968b1`, se ejecutó una vez el 19/12/2026, de 17:47:35 a 18:20:06 hora de Lima, antes del vencimiento. El preflight verificó vigencia, bytes del sobre, fixture, herramientas, fuentes, inventario E01–E09, custodia nueva, baseline D.5, imagen PostgreSQL 16 local y enlace exclusivo `127.0.0.1:55433`.

Los **73 destinos V18 iniciados** completaron la cadena de target, V1–V18, manifest, bootstrap, ACL, open y CONNECT mediante el harness. Se conciliaron **219 recibos**, 73 de cada fase (target, manifest y open), con los documentos, digests, observaciones, identidad del contenedor y OID. Ningún destino V17 empezó. JUnit registró `E_INTEGRAL_STOP: FAILED` y el supervisor detuvo Maven y el broker con código 1. No hubo arranques ni recibos posteriores al fallo. Al cierre no quedaban publicaciones Docker ni listeners para el puerto aprobado. El sobre queda consumido.

El primer fallo fue `AnalysisIdempotencyServiceIntegrationTest.acceptedRequestReplaysOriginalResponseWithoutAnotherAdmission`, en la comparación exacta de la respuesta inicial y su replay. El XML muestra el mismo ID de análisis y el mismo estado, con `createdAt` del replay **un microsegundo posterior** al original. `AnalysisCreationPersistenceService` prepara un instante truncado a microsegundos, pero `JpaAuditAdapter.insert` lo reemplaza en la entidad con el instante de auditoría de `AuditValuesFactory`. La respuesta inicial trunca ese valor otra vez y el replay lee `DT_FECHA_INS` persistido. La diferencia observada concuerda con el redondeo de fracciones de microsegundo al persistir. [Código de pgjdbc 42.6.2](https://github.com/pgjdbc/pgjdbc/blob/REL42.6.2/pgjdbc/src/main/java/org/postgresql/jdbc/TimestampUtils.java#L626-L660).

**Restauración de `CK_IDEMPOTENCIA_ANALISIS_07` pendiente de comprobación dinámica.** La guarda bloqueó `purgeNeverDeletesAnInProgressClaimWhoseLeaseIsStillValid` antes de crear su destino. El XML acredita que el caso quedó detenido al cargar el contexto y que no alcanzó la suspensión ni el restablecimiento del CHECK. Se verificaron los hashes del fixture aprobado y del helper. Cuando el caso se ejecute, su `finally` restaura el CHECK mediante `ADD CONSTRAINT … CHECK` sin `NOT VALID`, que valida las filas existentes si el DDL retorna correctamente. El registro de custodia refleja caso bloqueado y ausencia de recibo asociado. [PostgreSQL 16, `ALTER TABLE`](https://www.postgresql.org/docs/16/sql-altertable.html#SQL-ALTERTABLE-NOTES).

| Clase con XML íntegro | Éxitos | Fallos | Errores |
|---|---:|---:|---:|
| `AnalysisAdmissionHttpIntegrationTest` | 4 | 0 | 0 |
| `AnalysisAdmissionServiceIntegrationTest` | 12 | 0 | 0 |
| `AudioAnalysisIntegrationTest` | 27 | 0 | 0 |
| `ImageAnalysisDisabledIntegrationTest` | 1 | 0 | 0 |
| `ImageAnalysisIntegrationTest` | 11 | 0 | 0 |
| `PdfAnalysisIntegrationTest` | 15 | 0 | 0 |
| `AnalysisIdempotencyServiceIntegrationTest` | 2 | 1 | 8 |
| `TextAnalysisIntegrationTest` | 0 | 0 | 23 |
| `GuidanceIntegrationTest` | 0 | 0 | 7 |
| `GuidanceViewIntegrationTest` | 0 | 0 | 9 |
| **Total** | **72** | **1** | **47** |

Los 10 XML íntegros suman 120 casos y cero omitidos. Los 47 errores de esos XML derivaron del cierre de destinos. Se preservó aparte el XML truncado de `IdentipatIaApplicationTests`, interrumpido al detener Maven, sin sumar su contenido parcial a los totales. La evidencia privada del run `e01e_45003dde2a7e4e28` contiene XML, logs, observaciones, documentos y recibos.

| Evidencia de custodia | SHA-256 |
|---|---|
| `integral-reconciliation.json` | `65aa591772ceac888b37f0950081a9e4c4bbcc0cda75edbc57333b09428afdb7` |
| `idempotency-replay-failure.json` | `f0c0e71cb9de220a599099172168cf934e8e5ce83c1ffddb160b5ceba3cea792` |
| `purge-constraint-restoration.json` | `6fbbb60a95ccd61e391ba572d60295b9d979961f5f7027863fc79bbf3cea3871` |
| XML truncado de `IdentipatIaApplicationTests` | `95ec9809dbcffeb323f83668ccdb0c7408decd1f82f4d49dd53c384ccfbd9cfc` |

| Criterio de aceptación | Estado y alcance acreditado |
|---|---|
| E-V01 | Conforme para la corrida. Preflight, entorno y línea base verificados. |
| E-V02 | Parcial. Se respetaron las autorizaciones y se conciliaron 219 de 466 recibos previstos. |
| E-V03 / E01 | Parcial. V1–V18 y apertura en 73 destinos. Resta la clase de contrato físico completo. |
| E-V04 / E02 | Pendiente. Cero destinos V17 iniciados. |
| E-V05 / E03 | Parcial. Bootstrap y cotejo del fixture en los 73 destinos. Restan los negativos de contrato. |
| E-V06 / E04 | Parcial. ACL y habilitación de CONNECT bajo open en los 73 destinos. Restan los negativos de matriz ACL. |
| E-V07 / E05 | Parcial. RuntimeGate del harness y contextos Spring de los destinos ejecutados. Los casos de main quedan pendientes. |
| E-V08 / E06 | Parcial. Evidencia de admisión y modalidades ejecutadas. Restan escritores, contextos y actores no alcanzados. |
| E-V09 / E07 | Parcial. Pasaron AUDIO, IMAGE, IMAGE deshabilitada y PDF. TEXT quedó bloqueado. |
| E-V10 / E08 | Parcial. Pasaron admisión por servicio y dos casos de idempotencia. El replay divergió en `createdAt`. Quedan pendientes purga, comprobación del CHECK restablecido y los casos de concurrencia restantes. |
| E-V11 / E09 | Parcial. Pasaron los casos de retención de PDF e IMAGE. Restan contrato físico, legal y consultas operativas. Los históricos conservan su alcance independiente. |
| E-V12 | Parcial. XML íntegros, archivo truncado y recibos preservados. La regresión pura de §36 sigue registrada y queda pendiente completar la cobertura y la conciliación integral. |

F2-BD-01E queda **PARCIAL**. Se preservan por separado las evidencias de §35. La corrida mantuvo V1–V18, Flyway y las guardas D.4. No se ejecutaron históricos.

## 38. Replanificación de la validación y siguiente alcance

F2-BD-01E permanece **PARCIAL**. Las corridas §35 (`e01e_61f1e06f41884712`, 73 éxitos, 74 aperturas, 222 recibos) y §37 (`e01e_45003dde2a7e4e28`, 72 éxitos, 73 aperturas, 219 recibos) conservan su evidencia por separado. La segunda falló realmente en el replay y bloqueó la purga antes de crear su destino. El fallo de preparación de la purga de §35 y el fallo de igualdad del replay de §37 son defectos distintos. Los errores posteriores de contexto y los métodos sin XML íntegro no acreditan defectos funcionales adicionales ni cobertura.

| Criterio | Estado y evidencia existente | Componentes y cambio que exige renovar evidencia | Validación pendiente estricta |
|---|---|---|---|
| E01 / E-V03 | Parcial. Migraciones y aperturas de §35 y §37; V1–V18 y única historia exitosa en P02 y P03 de §21. | V1–V18, Flyway, `BoundFlywayDataSource`, firmas D.5 y Hibernate. El cambio de sello no invalida los SQL ni el lock del piloto. El harness y su supervisión sí cambiaron y requieren conciliación en la línea final. | `EProvisioningContractIT` y `IdentipatIaApplicationTests` en los métodos de firma 19/290/147/22/2, vacío, ownership, validate, seis GUC y ausencia de fuga. |
| E02 / E-V04 | Pendiente en inventario E02. P04 de §21 acredita el mecanismo de rollback tardío, separado del contrato E02. No se iniciaron los diez V17 en §35 ni §37. | Staging V17, Flyway, las GUC, V18, semillas, historia y snapshots. Renovar si cambian los artefactos de staging o el lock, aunque el piloto siga siendo evidencia de su propia línea base. | Los diez `EPreV18GuardIT`, divergencias reclamadas, snapshots y rollback tardío E02. |
| E03 / E-V05 | Parcial. Bootstrap, cotejo institucional exacto y open por recibo en §35 y §37. | `BootstrapRunner`, fixture, broker, verificadores y secuencias. Fixture y código bootstrap se preservaron. Repetir el contrato si cambia su implementación, fixture o método de cotejo. | Negativos de digest, rollback de bootstrap, contraseña errónea, contenido/actores y no-op sin avance de secuencias. |
| E04 / E-V06 | Parcial. ACL y open válidos por el flujo D.4 en §35 y §37. | `PrivilegePlan`, `RuntimeDatabaseChecks`, OID, roles y permisos. El cambio de sello no altera la matriz ACL. | Matriz completa con PUBLIC/ownership/DML/DDL, CONNECT cerrado antes de open, OID inválido y controles negativos por objeto. |
| E05 / E-V07 | Parcial. RuntimeGate real del harness en §35/§37 y main negativo sin autorización en §31. El main positivo quedó bloqueado. | `RuntimeGate`, main, Spring/Hibernate y aprovisionamiento. El sello es relevante para el contexto y escritores, no cambia las guardas de arranque. | Main positivo con E04 conforme y verificación de overrides/destino/digest/rol/Hikari; conciliar el negativo en la regresión estable. |
| E06 / E-V08 | Parcial. Admisión, AUDIO, PDF e IMAGE acreditan escrituras en §35/§37. Persisten pendientes de escritores y varios flujos de guía, sesión, legal y acceso. | `AuditValuesFactory`, adaptadores JPA/JDBC, fábrica de contexto y escritores de 19 tablas. La normalización de INS/UPD afecta toda escritura auditada y exige renovar la evidencia temporal de los escritores en la línea final. | Matriz escritor/tabla, actores y tripletas con negativos, sesión/CSRF/cookies, términos, guía y acceso ajeno sobre la nueva precisión. |
| E07 / E-V09 | Parcial. AUDIO 27, PDF 15, IMAGE 11 y modalidad deshabilitada 1 pasaron por separado en §35 y §37. TEXT quedó bloqueado. | `AnalysisCreationPersistenceService`, auditoría, entrada, documentos, worker y resultado. Cambió la precisión del `createdAt` entregado/persistido y deben renovarse los asserts de creación y DTO; la antigua evidencia de bytes y comportamiento de proveedor permanece referenciada a su versión. | TEXT completo y confirmación de igualdad persistencia/respuesta exacta; renovar creación y persistencia auditadas de las cuatro modalidades en la línea final. Cotejar rollback, metadatos, BYTEA/JSONB, reporte, snapshot y resultado 1:1. |
| E08 / E-V10 | Parcial. Doce pruebas de admisión y dos de idempotencia pasaron en §37. En §37 falló el replay y la purga quedó bloqueada; en §35 el fixture de purga falló antes de la operación. | Idempotencia, auditoría, admisión, locks, transacciones, leases y clock PostgreSQL. Los cambios de precisión y del fixture invalidan la evidencia previa del replay/purga para la línea actual. Las reglas y la fuente temporal PostgreSQL permanecen. | Primero el selector de tres métodos de abajo. Después, completar recuperación, fencing, replay por sesión, rollback y la concurrencia pendiente de TEXT, guía, vistas y aceptación, con nuevas raíces. |
| E09 / E-V11 | Parcial. Retención PDF/IMAGE pasó en §35/§37. Queries, CSV, legal y contrato físico completo siguen pendientes. Históricos separados sin ejecutar en este alcance. | Consultas, joins, tipos, timestamps Lima/UTC, retención por `DT_ULTIMO_CAMBIO` y FK. El sello puede afectar orden o límites en fixtures auditados, por lo que se renuevan las aserciones temporales pertinentes. | `OperationalAnalysisQueryIntegrationTest`, `OperationalAnalysisDatasetIntegrationTest`, reporting, legal y contrato de FK/cascade y tipos. Los cinco históricos exigidos permanecen en alcance separado, sin autorización en este trabajo. |

E-V01 y E-V02 tienen evidencia de preflight, autoridad y recibos aprobados en sus sobres respectivos. Deben verificarse de nuevo para cada sobre. E-V12 permanece pendiente hasta cubrir todos los métodos y criterios sobre una línea base estable, reconciliar los artefactos y garantizar la limpieza. La matriz D.5 sigue siendo el inventario de aceptación; esta vista documenta el estado, la vigencia y las pruebas restantes.

### Cambios comprobados de código y operación

`AuditValuesFactory` entrega sellos INS/UPD UTC a precisión de microsegundo mediante truncamiento antes de pasarlos a JPA o JDBC. Se eligió la fábrica porque ambos adaptadores comparten el destino PostgreSQL y el sello sustituye la fecha inicial de `Analysis`. La respuesta de creación devuelve ese mismo valor de entidad y el replay sigue leyendo `DT_FECHA_INS`. Se conserva la igualdad exacta. El cambio afecta la precisión de sellos persistidos, sin modificar el reloj de PostgreSQL ni las reglas de admisión, TTL, lease o retención. La regresión pura usa un reloj fijo con 999 ns sobrantes y exige igualdad entre el instante auditado de la entidad y la respuesta; también coteja el mismo instante en los dos adaptadores para INS/UPD.

El caso excepcional de purga conserva su cronología y limpieza por fila. Después del `ADD CONSTRAINT` consulta `pg_catalog.pg_constraint` por esquema, tabla, nombre y tipo exactos y exige `convalidated`. Un fallo de restauración o validación se clasifica como crítico. La prueba negativa aparte exige `23514` del CHECK exacto `CK_IDEMPOTENCIA_ANALISIS_07`. El supervisor acepta el resultado incremental exitoso solo con XML fresco de los tres métodos y con la marca del catálogo emitida por el caso de purga.

El listener usa un criterio positivo de continuidad. Los métodos revisados de idempotencia, admisión e IMAGE se marcan individualmente. Una aserción del cuerpo de uno de esos métodos sin causa ni errores suprimidos puede continuar si RuntimeGate había validado el destino y su limpieza se verificó con ausencia del contenedor por ID y retirada del material TLS. La única excepción de fixture reconocida es `23514` de `CK_IDEMPOTENCIA_ANALISIS_05` en el UPDATE de preparación de purga. Errores de setup, TLS, privilegios, seguridad, caso no clasificado, fallo desconocido, auditoría de custodia incompleta o cleanup no confirmado cierran la guarda global. Los negativos aprobados que pasan conservan estado exitoso. El supervisor vigila la señal crítica y la vigencia antes de emitir; un fallo funcional conserva el resultado Maven fallido y permite terminar los escenarios autorizados e independientes. El piloto estricto conserva su secuencia.

Compilación `test-compile` Maven Wrapper offline conforme. **220 pruebas puras en 42 clases** sin fallos, errores ni omitidos. Incluyen cierre seguro antes de continuar, TLS encapsulado, error de contexto, excepción desconocida, falta de evidencia de cierre y vencimiento. **112 comprobaciones del broker** pasaron, incluidos rechazo cruzado del selector, señal crítica partida en el log y ausencia de la validación de CHECK en el XML. Se verificaron 13 scripts PowerShell y `git diff --check`. SHA-256 del log `backend/target/e-replan-final-verification.log` `ee92fe4d31f76d77800fd8575f7d9002ba7c09e04ce3fee4f51b46f42841c325`. La política revisada y la corrección aún requieren evidencia dinámica.

### Siguiente corrida específica y secuencia de cierre

El borrador `E01E-f3b4465fca4841b7b931` tiene SHA-256 `59d090266dafc3c88cd76e0ea41ab1d41d2f36dc434f408767e6f8d932e19986`, run `e01e_7299c53116f24624`, propósito `E_INCREMENTAL` y vigencia local 19/12/2026 18:44:17 a 19/12/2026 20:44:17, hora de Lima. Inventario `idempotency_service_1`, `idempotency_service_2`, `idempotency_service_3`; tres V18 nuevos, cero V17 y hasta nueve recibos. Docker local `desktop-linux` con PostgreSQL 16 y puerto `127.0.0.1:55433` comprobado mediante enlace exclusivo del host. El sobre fija hashes, origen de fixture, entorno, selector y raíces privadas nuevas.

- Scope `C:\Users\HP\AppData\Local\Temp\identipat-e01e_7299c53116f24624\scope.draft.json` y fixture externo `C:\Users\HP\AppData\Local\Temp\identipat-incremental-fixture-d6d12e30f7cf47a0bfc0e99333c639a1.json`, SHA-256 `f79bf81a92c315b3844eee6d057086dedf693dd46a1f942aaaaae81e9b184dab`.
- Fuentes de producción vinculadas. `AuditValuesFactory` `b716fba26f6ecad3ca3e622be027086b7fe6c0c3f7479a1a22172a8943ca261a` y `AnalysisCreationPersistenceService` `951d91fb782c53c1e194c9ce2700de5c8c35b098551b0b5e07acc95c75273e6d`. El JSON incluye los demás hashes de herramientas, guardas y fuentes.
- Métodos autorizables: `acceptedRequestReplaysOriginalResponseWithoutAnotherAdmission`, `purgeNeverDeletesAnInProgressClaimWhoseLeaseIsStillValid` y `databaseRejectsAClaimLeaseOutsideItsRetentionWindow`. El orden de JUnit no se usa para identificar el método: cada XML y recibo se correlaciona con el contenedor y su escenario.

1. Con aprobación explícita del borrador, ejecutar y conciliar exclusivamente esos tres casos. Verificar igualdad exacta del replay, supervivencia del lease, restauración validada del CHECK y rechazo exacto por ese CHECK. Registrar los fallos originales y el efecto de cada guarda.
2. Consolidar los defectos restantes por componente y corregirlos por conjunto. Pedir scopes nuevos y limitados para cubrir el contrato E01/E03/E04/E05, E02 V17 y los grupos funcionales pendientes de E06–E09 que detalla la matriz. Ampliar la selección solo cuando una dependencia justifique renovar evidencia.
3. Con los defectos conocidos resueltos, fijar la línea base y solicitar un nuevo `E_INTEGRAL` con los 162 destinos. Reconciliar todos los métodos y parámetros E01–E09, XML, recibos y limpieza. Si falla, analizar impacto antes de repetir. E-V11 conserva además la obligación de los cinco históricos bajo una autorización independiente. Hasta satisfacer todos los criterios, conservar estado **PARCIAL**.

## 39. Resultado incremental de idempotencia y alcance agrupado propuesto

El sobre `E01E-f3b4465fca4841b7b931`, SHA-256 `59d090266dafc3c88cd76e0ea41ab1d41d2f36dc434f408767e6f8d932e19986`, se ejecutó una vez el 19/12/2026, de 18:50:53 a 18:52:56 hora de Lima. El preflight confirmó el inventario exacto, vigencia, hashes del scope y fuentes, fixture, custodia nueva, Docker Desktop local, imagen PostgreSQL 16 y enlace exclusivo en `127.0.0.1:55433`. El supervisor terminó con código 0 antes del vencimiento. La JVM aplicó la política revisada y no registró fallos críticos ni funcionales. Se conciliaron tres aperturas V18 y nueve recibos, con observaciones, documentos, digests, contenedor y OID. Tras el cierre no quedaron publicaciones Docker ni listeners en 55433. El sobre está consumido.

| Destino | Prueba | Resultado acreditado |
|---|---|---|
| `idempotency_service_1` | `acceptedRequestReplaysOriginalResponseWithoutAnotherAdmission` | Pasó la igualdad exacta de respuesta, incluido `createdAt`. Se conservó una sola admisión y una sola creación. |
| `idempotency_service_2` | `purgeNeverDeletesAnInProgressClaimWhoseLeaseIsStillValid` | Pasaron las precondiciones temporales y de auditoría. La purga conservó la fila `IN_PROGRESS` con el mismo token y lease vigente. La consulta posterior en `pg_catalog.pg_constraint` confirmó nombre, esquema y tabla, tipo CHECK y `convalidated` de `CK_IDEMPOTENCIA_ANALISIS_07`. Surefire registró `E_PURGE_CHECK_RESTORED: CK_IDEMPOTENCIA_ANALISIS_07 validated` dentro del caso. |
| `idempotency_service_3` | `databaseRejectsAClaimLeaseOutsideItsRetentionWindow` | PostgreSQL rechazó el lease fuera de la ventana con SQLSTATE `23514` y la restricción exacta `CK_IDEMPOTENCIA_ANALISIS_07`. |

El XML fresco contiene tres éxitos, cero fallos, cero errores y cero omitidos. La custodia externa `e01e_7299c53116f24624` conserva las tres correspondencias método–destino y los artefactos originales.

| Evidencia | SHA-256 |
|---|---|
| XML Surefire `AnalysisIdempotencyServiceIntegrationTest` | `40d74b9c411da306b1ca683ef54c6e470ad8ab9a52218e6a5f0279f928d16bf4` |
| `integral-reconciliation.json` | `f4c0d133ed7aa9ddb3db8db30712ce8e43f0dd414518a525c0d5a7dfc1d22c2c` |
| `idempotency-incremental-evidence.json` | `bf01e8d2338e123afbf0ebc92962fda9a558b429f4eaabc56b2fd141bdb93b13` |

| Criterio | Estado al cierre de este incremento | Pendiente que cubre el grupo propuesto |
|---|---|---|
| E01 | Parcial. Tres cadenas V1–V18 adicionales con apertura conforme. | Contrato físico completo y validación Hibernate. |
| E02 | Pendiente en el inventario E02. El piloto P04 sigue como evidencia independiente. | Diez escenarios V17, snapshots, negativas y rollback tardío. |
| E03 | Parcial. Bootstrap y conformidad del fixture por tres nuevos recibos open. | Negativos de bootstrap, no-op y verificación integral de actores y contenido. |
| E04 | Parcial. Tres nuevas aperturas con ACL preparada y CONNECT autorizado. | Matriz ACL completa, negativos de grants, roles/OID y CONNECT previo a open. |
| E05 | Parcial. RuntimeGate del harness pasó en el incremento. | Main positivo y negativo, overrides y validación Hibernate. |
| E06 | Parcial. El flujo de idempotencia verifica la cronología y auditoría persistida tras la corrección. | Escritores y actores restantes, sesiones, guía, términos y renovaciones de evidencia relevantes para la precisión. |
| E07 | Parcial. Igualdad temporal en creación/replay por servicio acreditada. Se conservan AUDIO, PDF e IMAGE de §35 y §37 como evidencia de sus líneas base. | TEXT completo y selección dirigida de creación/replay y persistencia auditadas de PDF, AUDIO e IMAGE. |
| E08 | Parcial. **Cerrados en la línea actual** los pendientes de replay exacto, purga con lease vigente, restauración validada del CHECK y rechazo por ese CHECK. | Ocho métodos de idempotencia ajenos a este incremento y concurrencia, recuperación y rollback restantes. |
| E09 | Parcial. Se conserva la evidencia anterior de retención PDF/IMAGE. | Reportes, consultas, filtros Lima/UTC, tipos, FK/cascade y retención seleccionada. Históricos separados. |

E-V01 y E-V02 se acreditaron para este sobre. E-V12 conserva el resultado puro de §38 y requiere la evidencia pendiente del alcance agrupado y la futura regresión final sobre una línea base estable. Las evidencias de este incremento, §35 y §37 se citan por separado.

### Único alcance agrupado propuesto para los pendientes

Un lote serial E01–E09 de **92 destinos V18 y 10 V17**, máximo 286 recibos. Inventario propuesto: cinco destinos V18 de contrato y flujos compartidos, 74 V18 de clases pendientes y 13 V18 de confirmación dirigida. Cada prefijo parametrizado emplea únicamente sus sufijos consecutivos desde `_1` hasta la cuota de la selección. El nombre de escenario no se usa para deducir el método. Mantener `127.0.0.1:55433`, PostgreSQL 16 local, TLS verify-full, roles D.4, custodia nueva y política revisada. El grupo excluye el piloto, los tres casos recién acreditados y los históricos.

| Selección | Destinos |
|---|---:|
| `EProvisioningContractIT`, `IdentipatIaApplicationTests`, `EMainGateIT`, `EMainGateNegativeIT`, `StandardSessionIntegrationTest` y `UserListingIntegrationTest`. El main negativo no crea destino. | 5 V18 |
| `EPreV18GuardIT`, inventario E02 completo conforme a la matriz D.5. | 10 V17 |
| Clases completas todavía pendientes: `TextAnalysisIntegrationTest`, `PersistentConsentIntegrationTest`, `ReportingIntegrationTest`, `GuidanceIntegrationTest`, `GuidanceViewIntegrationTest`, `OperationalAnalysisDatasetIntegrationTest` y `OperationalAnalysisQueryIntegrationTest`. | 66 V18 |
| `AnalysisIdempotencyServiceIntegrationTest`, ocho métodos restantes: conflicto de payload y aislamiento de usuarios, replay por sesión, claims concurrentes, recuperación y fencing, renovación de retención, release/reclaim, rollback de aceptación y claves inválidas o ausentes. | 8 V18 |
| `AnalysisAdmissionHttpIntegrationTest`: `standardTextHttpFlowPersistsAcceptedAdmission`, `standardPdfAndAudioUsePythonDoublesAndPersistAcceptedAdmissions`. | 2 V18 |
| `AnalysisAdmissionServiceIntegrationTest`: `confirmationAtomicallyPersistsAnalysisInputAndAcceptedAdmission`, `confirmationFailureAfterFlushRollsBackAnalysisAndInput`. | 2 V18 |
| `AudioAnalysisIntegrationTest`: `acceptedAudioReplayDoesNotInvokeWhisperTwice`, `standardAudioPersistsSafeMetadataAndUsesExistingWorkerPipeline`. | 2 V18 |
| `PdfAnalysisIntegrationTest`: `acceptedPdfReplayDoesNotInvokePreprocessingTwice`, `standardPdfPersistsMetadataAndUsesExistingWorkerPipeline`, `retentionDeletesOnlyTerminalPdfAfterConfiguredWindow`. | 3 V18 |
| `ImageAnalysisIntegrationTest`: `acceptedReplayPersistsNormalizedBytesOnceAndConflictsOnDescription`, `fakeProviderCompletesImageAnalysisWithExistingResultSchema`, `imageInsertionFailureRollsBackAnalysisAndInput`, `workerPreparesImagePromptAttachmentAndRetentionOnlyDeletesTerminalImage`. | 4 V18 |

El recorte conserva de §35/§37 la evidencia vigente sobre MIME, tamaño, modalidad deshabilitada, límites y errores controlados de proveedores, y las ventanas y locks de admisión que usan tiempo PostgreSQL. Renueva los puntos que escriben, devuelven o comparan timestamps y auditoría, además de las clases pendientes. Antes de ejecutar, fijar este selector y su inventario en los mecanismos existentes y someter un único sobre concreto con hashes, vigencia y raíces nuevas para aprobación expresa. En este turno no se modificó infraestructura de prueba ni se preparó o consumió otra autorización. La regresión integral, los históricos y el cierre final mantienen su autorización separada.

## 40. Sobre agrupado pendiente de aprobación

Se preparó un único sobre `E_GROUPED` para el lote E01–E09 acordado en §39. ID `E01E-7448d1250b43401fb4df`, SHA-256 `baeeb64d13849dc1c08c24378e0c09dd5c9f2ccc4a107a1ae86dd551f67501a9`, run `e01e_e101284e8ade42f4`. Vigente desde 19/12/2026 19:06:27 hasta 20/12/2026 03:06:27, hora de Lima. Contiene **92 destinos V18 y 10 V17 nuevos**, máximo 286 recibos, y el selector exacto de 20 clases completas o métodos seleccionados según §39. Los tres resultados focalizados y la evidencia vigente que no depende de la precisión temporal se conservan en sus corridas originales.

- Sobre `C:\Users\HP\AppData\Local\Temp\identipat-e01e_e101284e8ade42f4\scope.draft.json` y fixture externo `C:\Users\HP\AppData\Local\Temp\identipat-grouped-fixture-10f55676cd2649f78af528071a7990f2.json`, SHA-256 `f79bf81a92c315b3844eee6d057086dedf693dd46a1f942aaaaae81e9b184dab`. Las raíces externas nuevas de aprobaciones, digests, secretos, recibos y evidencia están vacías.
- Docker Desktop `desktop-linux`, Engine `29.7.2`, imagen PostgreSQL 16 local `sha256:f1c3376c26f2609ab9f29f71f824103fe2fcd8ee0346485cb6122a4f93df6f94` y `127.0.0.1:55433`. El puerto estaba libre y pasó una comprobación de enlace exclusivo del host. No se inició PostgreSQL ni se creó ningún contenedor.
- Huella de rutas y bytes de `backend/src`, POM y Maven Wrapper `efb1e1aca7411dcd759713648a8e97ffda3f8023e24bb55c5cd054827d17782e`. El JSON vincula además el fixture, migración V18, fuentes y herramientas de supervisión, broker y runner. El selector y los 102 destinos se contrastan con el plan fijo antes de emitir autorizaciones. El runner obtiene el selector por el propósito aprobado.

Los cambios de esta preparación se limitaron a incorporar el propósito `E_GROUPED` en el generador, validador, runner y supervisor existentes, y a probar el contrato de selección e integridad. No se modificaron Java, Flyway, V1–V18, D.4 ni la política de fallos. Continúan los escenarios independientes ante un fallo funcional clasificado y con cierre demostrado. Ante fallo crítico o desconocido, se aplica la parada global. Al cierre se conciliará la evidencia por método, recibo y destino y se consolidarán los defectos sin contar errores derivados como defectos adicionales.

Pasaron 122 comprobaciones puras del broker, incluida la correspondencia con los métodos declarados, el rechazo de inventarios cruzados y las huellas alteradas. Se validó la sintaxis de los 13 scripts PowerShell y `git diff --check`. Las 220 pruebas Maven puras ya acreditadas en §38 conservan su referencia a la línea Java sin cambios. Este sobre requiere aprobación expresa del ID y SHA-256 y un nuevo preflight antes de la ejecución. Los históricos y la regresión integral están fuera de este sobre.

## 41. Resultado del lote agrupado E01–E09

El sobre `E01E-7448d1250b43401fb4df`, SHA-256 `baeeb64d13849dc1c08c24378e0c09dd5c9f2ccc4a107a1ae86dd551f67501a9`, se ejecutó una vez el 19/12/2026, de 19:10:12 a 19:28:52 hora de Lima. El preflight verificó vigencia, selector, huella de fuentes, fixture, custodia nueva, imagen PostgreSQL 16 local e inventario de 92 V18 y 10 V17 y confirmó el enlace exclusivo en `127.0.0.1:55433`. Se verificaron de nuevo los hashes vinculados de las fuentes al final. El supervisor terminó con código 1 antes del vencimiento.

Se iniciaron **38 destinos V18**, todos con target, manifest y open. Se conciliaron **114 recibos** con sus documentos, digests, observaciones, identidades, operación y OID. No se inició V17. La guarda impidió nuevos arranques y emisiones tras el caso que falló. Se comprobó que no quedaron publicaciones Docker ni listeners en el puerto. El sobre está consumido.

| Clase con XML íntegro | Éxitos | Fallos | Errores |
|---|---:|---:|---:|
| `AnalysisAdmissionHttpIntegrationTest` | 2 | 0 | 0 |
| `AnalysisAdmissionServiceIntegrationTest` | 2 | 0 | 0 |
| `AudioAnalysisIntegrationTest` | 2 | 0 | 0 |
| `ImageAnalysisIntegrationTest` | 4 | 0 | 0 |
| `PdfAnalysisIntegrationTest` | 3 | 0 | 0 |
| `AnalysisIdempotencyServiceIntegrationTest` | 8 | 0 | 0 |
| `TextAnalysisIntegrationTest` | 16 | 1 | 6 |
| `GuidanceIntegrationTest` | 0 | 0 | 7 |
| `GuidanceViewIntegrationTest` | 0 | 0 | 9 |
| **Total** | **37** | **1** | **22** |

Nueve XML íntegros acreditan 60 casos, cero omitidos, tres bloqueos directos de la guarda y 19 errores derivados del umbral de recarga de contexto. Se preservó aparte el XML truncado de `IdentipatIaApplicationTests` sin incluirlo en el total. Los 22 errores posteriores al primer fallo no son defectos funcionales adicionales.

**Único defecto confirmado.** `completeHttpFlowIsAsyncDurableAndDoesNotExposeInvocationMetadata` en `text_analysis_17` llegó al HTTP del reporte JSON después del worker y de la persistencia del resultado. Falló en `TextAnalysisIntegrationTest.java:267` al comparar `$.disclaimer.version`. El test exige el literal **2**. El fixture aprobado fija **3**, que es el valor observado en el reporte. La aserción quedó desalineada con el bootstrap de E. `ReportingIntegrationTest` ya usa `database.manifest().disclaimer().version()` para el mismo contrato. La prueba de TEXT no está clasificada como continuable, contiene aserciones funcionales y de acceso, y se detuvo con `E_INTEGRAL_STOP: FAILED`. El supervisor registró parada por fallo crítico o no clasificado. No se invocó una excepción a la guarda ni se corrigió el test en esta corrida.

El registro privado del run `e01e_e101284e8ade42f4` asocia métodos y destinos por el identificador del contenedor cuando consta en Surefire. El XML, el cotejo de la versión del aviso, los recibos y los logs se conservan en la custodia original.

| Evidencia | SHA-256 |
|---|---|
| `integral-reconciliation.json` | `9926b922f3be8577684e1f260061c664dd0a991198758a8a6ecbfb149f5118f5` |
| `grouped-case-classification.json` | `4f94b3d3ac9461010a82a5a8c5f273b9f501745b5813aea66036ca4780e533af` |
| `grouped-root-cause.json` | `881779d8f10b9635a02dc49c1afa7a93f20dc1e7f025be68943ea5b558d4c513` |
| XML íntegro de `TextAnalysisIntegrationTest` | `10c4937c5300402628b19c952d07be462641be32936d761742f0fd5ade19e1ca` |
| XML truncado de `IdentipatIaApplicationTests` | `b92069e5f12902c65a6174a218ac49c268dfbb70e8240a8acc8b77abefebcc34` |

### Matriz consolidada de cumplimiento

| Criterio | Evidencia consolidada y estado | Pendiente específico |
|---|---|---|
| E01 / E-V03 | Parcial. Las 38 cadenas V1–V18 y aperturas de esta corrida se suman como referencia separada a las de §35, §37 y §39. El piloto conserva su evidencia independiente de lock e historia. | `EProvisioningContractIT` y `IdentipatIaApplicationTests` para firma física, historia, checksums, vacío, ownership, seis GUC, ausencia de fuga y Hibernate validate. |
| E02 / E-V04 | Pendiente. Cero V17 iniciados. P04 aporta el rollback tardío de su piloto, con alcance propio. | Los 10 escenarios de `EPreV18GuardIT` con negativos y snapshots, incluido rollback tardío. |
| E03 / E-V05 | Parcial. Bootstrap y cotejo institucional aceptados para las 38 aperturas nuevas. | Contrato de seis tablas, actores, contenido, negativos de digest/rollback/contraseña y no-op de secuencias. |
| E04 / E-V06 | Parcial. Aperturas ACL y CONNECT bajo open acreditadas en los 38 destinos. | ACL completa, PUBLIC, roles, ownership, DDL y DML negativos, CONNECT previo y rechazo de OID/open. |
| E05 / E-V07 | Parcial. RuntimeGate del harness operativo en esta corrida. Main negativo acreditado en §31 para aquella línea base. | Main positivo y negativo en la línea vigente, Hibernate y negativos de RuntimeGate. |
| E06 / E-V08 | Parcial. Admisión, idempotencia y las cuatro modalidades aportan evidencia auditada. TEXT acreditó sesión, CSRF, consentimiento, aislamiento por actor y expiración. | Contrato de escritores y tripletas en catálogo, `StandardSessionIntegrationTest`, `UserListingIntegrationTest`, `PersistentConsentIntegrationTest`, `GuidanceIntegrationTest` y `GuidanceViewIntegrationTest`, más los métodos TEXT pendientes que cubren acceso. |
| E07 / E-V09 | Parcial. Pasaron las nueve verificaciones agrupadas de AUDIO, IMAGE y PDF y 16 casos TEXT. El caso de flujo TEXT llegó hasta el reporte JSON y falló al comprobar la versión del aviso. | Corregir la expectativa y completar el flujo TEXT hasta el final; verificar renderer PDF controlado y compatibilidad V10 en los casos bloqueados. |
| E08 / E-V10 | Parcial. Pasaron los ocho casos restantes de idempotencia y las cuatro pruebas dirigidas de admisión. Los tres casos focalizados de §39 conservan su evidencia. TEXT acreditó `SKIP LOCKED`, retry, concurrencia y rollback de resultado/contexto. | Lease vencido frente a lease activo en TEXT, concurrencia de guías, activación de aviso, primera vista y aceptación persistente. |
| E09 / E-V11 | Parcial. Pasaron retención PDF/IMAGE y el negativo de contexto de acceso y FK STANDARD de TEXT. El reporte JSON devolvió el aviso del fixture, pero su prueba quedó incompleta. | Consultas operativas dataset/query, filtros Lima/UTC, CSV, historia de reporte y aviso, compatibilidad V10, firmas de tipos y FK/cascade. Históricos separados y sin autorización en este turno. |

### Pendientes para cerrar F2-BD-01E

1. Corregir, con autorización para el cambio, la expectativa del aviso en TEXT contra el manifiesto aprobado, preservando el fixture, el contrato de respuesta y las comprobaciones de seguridad del mismo método. Revisar la vigencia de las aserciones sobre datos de bootstrap en las clases pendientes. La búsqueda en las integraciones no identificó otro literal numérico para `$.disclaimer.version`.
2. Validar bajo un nuevo alcance el caso TEXT corregido y los seis TEXT que la guarda bloqueó: `missingInactiveOrNonAdminBearerCannotCreateAnalysis`, `malformedIdempotencyKeyFailsBeforeCreatingAnalysis`, `unexpectedPdfRendererFailureReturnsControlledJsonErrorForStandardSession`, `getPreservesHistoricalV10ResultWithoutReinterpretingIt`, `expiredLeaseAbandonsStartedAttemptButActiveLeaseDoesNot` e `invalidBearerNeverFallsBackToValidStandardCookie`. Completar ambas clases de guía y los 11 grupos sin XML completo: `EProvisioningContractIT`, `EPreV18GuardIT`, `EMainGateIT`, `EMainGateNegativeIT`, `IdentipatIaApplicationTests`, `StandardSessionIntegrationTest`, `UserListingIntegrationTest`, `PersistentConsentIntegrationTest`, `ReportingIntegrationTest`, `OperationalAnalysisDatasetIntegrationTest` y `OperationalAnalysisQueryIntegrationTest`. El inventario pendiente de esta corrida consta de 54 V18 y 10 V17 que no iniciaron, más el caso que falló y necesitará destino V18 nuevo si se revalida. La comparación de impacto determina si se renueva evidencia ya acreditada.
3. Consolidar fallos verificados y, tras resolverlos, completar la regresión final sobre una línea base estable con un nuevo sobre aprobado. Mantener E-V11 con los cinco históricos de alcance separado y E-V12 con totalidad de métodos y criterios, XML íntegros, recibos, hashes y limpieza conciliados.

E-V01 se verificó en esta corrida. E-V02 acredita la aplicación de guardas y la conciliación de 114 de 286 recibos máximos. E-V12 se mantiene parcial. F2-BD-01E permanece **PARCIAL**. No se modificaron fuentes, infraestructura de pruebas, Flyway, V1–V18 ni D.4. No se iniciaron otra corrida, históricos ni regresión integral.

## 42. Corrección del aviso TEXT y sobre agrupado de pendientes

Se corrigió `TextAnalysisIntegrationTest.completeHttpFlowIsAsyncDurableAndDoesNotExposeInvocationMetadata` para comparar `$.disclaimer.version` exactamente con `database.manifest().disclaimer().version()`. El fixture conserva sus bytes aprobados y declara la versión **3**. La revisión de las pruebas de reporting, dataset operativo, aceptación de contenido legal y TEXT no detectó otra expectativa numérica desalineada con la versión inicial del aviso. Las comprobaciones del schema de resultado histórico se refieren a otro contrato y se conservaron.

Se aplicó la clasificación existente `@FunctionalScenario` a los casos de error controlado del renderer, representación de un resultado V10 almacenado en V18 y recuperación de lease vencido. El caso integral del aviso y los negativos de credenciales conservan la evaluación estricta porque incluyen comprobaciones de aislamiento o acceso. No se modificaron el listener, la política de parada, la lógica productiva ni D.4.

La evidencia de las **37 pruebas exitosas, 38 aperturas y 114 recibos** de §41 se preserva con los mismos hashes y su custodia original. La verificación reconstruyó en memoria la huella anterior revirtiendo solo los cambios puntuales de `TextAnalysisIntegrationTest` y obtuvo el digest del sobre consumido. Se cotejaron los 65 escenarios del nuevo inventario contra los destinos sin target de §41 y un nombre adicional. El selector no incluye ninguno de los 37 métodos ya acreditados. Se conservan también por separado los tres casos focalizados de §39.

| Criterio | Selección pendiente vinculada al nuevo sobre |
|---|---|
| E01 | Contrato físico y catálogo en `EProvisioningContractIT` e `IdentipatIaApplicationTests`. |
| E02 | Los diez V17 de `EPreV18GuardIT`, con negativos, snapshots y rollback tardío. |
| E03–E04 | Casos de bootstrap, secuencias, apertura controlada y matriz ACL del contrato V18. |
| E05 | Main positivo y negativo, Hibernate y casos negativos de RuntimeGate. |
| E06 | Escritores y actores del contrato, sesiones, usuarios, guía, vistas, términos y los negativos de acceso TEXT pendientes. |
| E07 | Flujo TEXT con aviso corregido, renderer y compatibilidad del resultado V10 en un destino V18. |
| E08 | Lease activo frente a lease vencido y las interacciones concurrentes pendientes de guía, aviso y aceptación. Los métodos de idempotencia acreditados no se repiten. |
| E09 | Dataset, consultas operativas, reporting, tipos y FK/cascade. Los históricos de migración siguen bajo alcance separado. |

El selector TEXT incluye exactamente el caso fallido y estos seis métodos bloqueados, cada uno una vez:

- `missingInactiveOrNonAdminBearerCannotCreateAnalysis`
- `malformedIdempotencyKeyFailsBeforeCreatingAnalysis`
- `unexpectedPdfRendererFailureReturnsControlledJsonErrorForStandardSession`
- `getPreservesHistoricalV10ResultWithoutReinterpretingIt`
- `expiredLeaseAbandonsStartedAttemptButActiveLeaseDoesNot`
- `invalidBearerNeverFallsBackToValidStandardCookie`

Se asignan `text_analysis_18` a `text_analysis_24` con contador inicial 17 únicamente en el runner de este lote. El orden de JUnit no fija la correspondencia final método–escenario. El control sustituye el selector anterior por 14 clases con el subconjunto de siete métodos TEXT, sin modificar la plataforma de pruebas ni preparar otro piloto.

Pasaron `test-compile` Maven offline y 13 pruebas puras de `EIntegralStopListenerTest` y `EPostgresReadinessTest`, sin fallos, errores ni omitidos. Pasaron 125 comprobaciones puras del broker, incluidas selección sin duplicados, rechazo de inventario/offset alterados y huella de fuentes. `git diff --check` pasó. SHA-256 de `backend/target/e-grouped-remainder-pure.log` `7007f53023634244589b7108449d019ce2476f0084abe64d9e2e82d7cb372cef`. V1–V18, Flyway y D.4 permanecen intactos.

**Sobre E_GROUPED pendiente de aprobación.** ID `E01E-7ca45b11ada4473ba3cb`, SHA-256 `1f6c664e2dc1fb0004c0c9aa7b8278426029568705151978599c2ec0df4a2db1`, run `e01e_6f40e573b30342d7`. Vigente desde 19/12/2026 19:37:57 hasta 20/12/2026 03:37:57, hora de Lima. El inventario vincula 54 V18 que no iniciaron, un V18 adicional para el caso fallido y 10 V17 que no iniciaron. Máximo 175 recibos. Docker Desktop local, PostgreSQL 16 y `127.0.0.1:55433` comprobado mediante enlace exclusivo del host.

- Scope `C:\Users\HP\AppData\Local\Temp\identipat-e01e_6f40e573b30342d7\scope.draft.json` y fixture externo `C:\Users\HP\AppData\Local\Temp\identipat-grouped-fixture-38e3fa46362d463bb4a25860a91ee864.json`, SHA-256 `f79bf81a92c315b3844eee6d057086dedf693dd46a1f942aaaaae81e9b184dab`. Custodia nueva y vacía.
- Huella de backend `79000003080729abb5e267ab84974309491e18f1692128ab417fe2ad2f5c9241` y SHA-256 del runner `9044d0640bf1b52ed19ea6963be92615d25979d9f1b27909dc40a7321eefc344`. Los demás hashes, el selector y el desplazamiento del contador constan en el sobre.

El alcance requiere aprobación expresa del ID y SHA-256 antes de iniciar. F2-BD-01E permanece **PARCIAL**. No se iniciaron operaciones dinámicas, históricos ni regresión integral.

## 43. Resultado del lote agrupado de pendientes

El sobre `E01E-7ca45b11ada4473ba3cb`, SHA-256 `1f6c664e2dc1fb0004c0c9aa7b8278426029568705151978599c2ec0df4a2db1`, se ejecutó una vez el 19/12/2026 de 19:40:17 a 19:57:11, hora de Lima. El preflight verificó vigencia, hashes, selector de 14 clases, fixture y custodia, inventario de 55 V18 y 10 V17, Docker Desktop local, imagen PostgreSQL 16 y enlace exclusivo en `127.0.0.1:55433`. Se verificaron de nuevo las fuentes aprobadas al terminar. El supervisor terminó con código 1 antes del vencimiento. El sobre quedó consumido.

Se iniciaron **41 destinos**, con 31 aperturas V18 y los 10 V17 previstos para E02. Se conciliaron **103 recibos** (41 target, 31 manifest y 31 open) con sus observaciones, documentos, digests, contenedores, operaciones y OID. No se observaron arranques ni emisiones posteriores a la parada. El puerto quedó sin listeners ni publicaciones Docker.

| Clase con XML Surefire fresco | Resultado | SHA-256 |
|---|---:|---|
| `TextAnalysisIntegrationTest` | 7/7 | `64ee97eb8e635e7a165b4f68e3149cbacd34b3125ae93dd77d95fa1937d42223` |
| `GuidanceIntegrationTest` | 7/7 | `38084decf3da1d3f88beaa897a6b713824e657d938857acd26a40d5c35f1d400` |
| `GuidanceViewIntegrationTest` | 9/9 | `82ec1c6f06b786e2996f7e8d433b199e31e386e2e5f87c0b513ca6875c1d773c` |
| `IdentipatIaApplicationTests` | 7/7 | `1bfd5dc024e97faa9dbbade9abb35e4316cc2ccdca1337fa81bb1a62f1ef779d` |
| `PersistentConsentIntegrationTest` | 5/5 | `93dc95ef0535810443c6780a50f839da54d3d41fb74ac9a75b698ff9ab3247e6` |
| `EMainGateIT` | 1/1 | `d8e72f4fc7409380ce9349660850569738067af2ed1247df1f927982db416084` |
| `EMainGateNegativeIT` | 1/1 | `40a4efd01308b82eecca5bded4dce466b85846abce000f3df460aea03a79c9ad` |
| `EPreV18GuardIT` | 10/10 | `550090bd8108adbc56351ebf67a5c5ccc0d5dd52549f358e0a49cd5a4fe47b06` |

Los ocho XML íntegros acreditan **47 éxitos**, cero fallos, cero errores y cero omitidos registrados. Este total no incluye la parada del contrato, que quedó sin XML. Se acreditaron en `text_analysis_18`–`text_analysis_24` la comparación exacta de la versión 3 del aviso y los seis métodos bloqueados en §41. Los diez métodos de `EPreV18GuardIT` pasaron, incluido el rollback tardío posterior al DELETE de semillas y el cotejo del snapshot restaurado. E02 queda acreditado para esta línea de ejecución.

**Parada en el contrato de aprovisionamiento.** `EProvisioningContractIT` fue la última clase iniciada. Flyway registró 18 migraciones exitosas y el broker emitió el recibo open de `provisioning_contract`. La JVM registró `E_INTEGRAL_STOP: FAILED` y el supervisor aplicó la parada global por fallo crítico o no clasificado. No hubo XML ni resumen de texto fresco de esa clase, ni una traza atribuible al disparo. El recibo open precede a la aplicación de `PrivilegePlan.open`, la comprobación de identidad runtime y RuntimeGate en el harness. Por ello, el recibo no permite distinguir un fallo posterior de setup de un fallo de prueba o cierre, ni afirmar que el contrato completó. No hay evidencia suficiente para adjudicar causa raíz o método. Las cinco clases posteriores no iniciaron destinos y su ausencia de resultados es efecto de la parada.

| Evidencia privada del run `e01e_6f40e573b30342d7` | SHA-256 |
|---|---|
| `integral-reconciliation.json` | `caa5e79139c5e0f9b54a66d492ea7f11fb596e3c520f8b1bf4d86e630b2e6e82` |
| `grouped-case-classification.json` | `037a0115fd34a49d83f713d940dc70fe4e222ac03ae65d5034aa461dac7f17df` |
| `contract-stop-evidence.json` | `930179d4e8ca0a2104df08d67e0cf0c2ce29ff09cac44f8b0467521d5c4eca91` |

### Cumplimiento consolidado de E01–E09

| Criterio | Estado y evidencia | Pendiente efectivo |
|---|---|---|
| E01 / E-V03 | Parcial. V1–V18 y los siete casos del contexto de aplicación se acreditaron. `provisioning_contract` tiene evidencia de historia y open, pero la clase quedó indeterminada. | Contrato físico completo, firma 19/290/147/22/2, GUC, vacío pre-bootstrap y comprobaciones de catálogo propias del contrato. |
| E02 / E-V04 | Acreditado en este lote. Diez destinos V17 y diez casos exitosos en un único XML, incluidos rechazos de GUC/identidad/datos y rollback tardío. | Verificaciones de cierre global según la línea estable. |
| E03 / E-V05 | Parcial. Bootstrap y cotejo institucional antes de open acreditados. | Resultados Surefire de negativos, no-op y comprobaciones de actores y contenido en `EProvisioningContractIT`. |
| E04 / E-V06 | Parcial. Se acreditan los recibos y aperturas previas del harness. | Matriz ACL completa y negativos de CONNECT, OID, PUBLIC, grants, DML/DDL, elevación y ownership en el contrato. |
| E05 / E-V07 | Parcial. Pasaron main positivo y negativo en la línea vigente y Hibernate del contexto de aplicación. | Negativos de RuntimeGate por destino, digest, rol y overrides del contrato, sin XML en esta corrida. |
| E06 / E-V08 | Parcial. TEXT, las siete pruebas de guías, las nueve de vistas y las cinco de consentimiento persistente pasaron; se conserva la evidencia de admisión y demás modalidades. | Contrato de auditoría de las 19 tablas y escritores; `StandardSessionIntegrationTest` y `UserListingIntegrationTest`. |
| E07 / E-V09 | Acreditadas las verificaciones funcionales por modalidad en la cobertura incremental. Pasó el flujo TEXT completo con aviso exacto, PDF y compatibilidad de resultado V10 en V18. Se preservan las verificaciones de AUDIO, PDF e IMAGE de los sobres respectivos. | Regresión integral final en la línea estable, bajo autorización separada. |
| E08 / E-V10 | Parcial. Acreditados el lease de TEXT, cronología y replay de idempotencia (§39 y §41), concurrencia de guías, primera vista y aceptación idempotente. | Concurrencia de aviso en `ReportingIntegrationTest` y cierre en la línea estable. |
| E09 / E-V11 | Parcial. Retención PDF/IMAGE de §41 y compatibilidad V10 en V18 de este lote acreditadas. | Reporting, dataset/query, filtros, CSV, tipos y FK/cascade del contrato. Los cinco históricos mantienen su tramo independiente. |

E-V01 pasó para este sobre. E-V02 acredita las guardas y la conciliación de 103 de los 175 recibos previstos. E-V12 sigue parcial. La evidencia de §39 y §41 permanece identificada por separado; no se suman esos XML como si fueran de esta corrida.

### Cierre pendiente

1. Determinar la causa de la parada de `EProvisioningContractIT`. Si los artefactos existentes no permiten localizarla, solicitar autorización para una reproducción acotada con un destino V18 nuevo y evidencia del resultado o la excepción antes de detener Surefire. No hay corrección funcional autorizada o identificada para aplicar por inferencia.
2. Completar los **24 V18 que no iniciaron**: 11 de `ReportingIntegrationTest`, 5 de `OperationalAnalysisDatasetIntegrationTest`, 6 de `OperationalAnalysisQueryIntegrationTest`, uno de `StandardSessionIntegrationTest` y uno de `UserListingIntegrationTest`. El contrato necesitará un destino nuevo para acreditar sus métodos. Preservar lo ya aprobado, incluido TEXT y E02.
3. Resolver los defectos que lleguen a confirmarse y renovar solo las validaciones afectadas. Para el cierre, completar y conciliar la regresión integral sobre una línea estable mediante autorización separada. Los cinco históricos siguen pendientes de su autorización específica.

F2-BD-01E permanece **PARCIAL**. No se modificaron fuentes, infraestructura de pruebas, Flyway, V1–V18 ni D.4. No se iniciaron otra corrida, regresión integral ni históricos.

## 44. Revisión forense del contrato y lote de cierre pendiente

Se preservaron los ocho XML íntegros, 47 éxitos, 31 aperturas V18, diez escenarios V17 y 103 recibos del run `e01e_6f40e573b30342d7`. La reconciliación y clasificación mantienen sus hashes `caa5e79139c5e0f9b54a66d492ea7f11fb596e3c520f8b1bf4d86e630b2e6e82` y `037a0115fd34a49d83f713d940dc70fe4e222ac03ae65d5034aa461dac7f17df`. Antes de cambiar código se verificó la huella aprobada de las fuentes. La selección nueva deja fuera los 47 métodos acreditados, incluso TEXT y los diez E02.

| Evidencia existente | Hallazgo |
|---|---|
| Maven y Surefire | Maven inició `EProvisioningContractIT` y registró la aplicación de las 18 migraciones. La clase no produjo XML ni resumen de texto fresco. Los archivos con ese nombre en `target` eran anteriores a la corrida. El único `.dumpstream` fresco es un aviso inicial de Surefire sobre el classpath; no contiene la excepción de la parada. |
| Broker y harness | Los recibos `target`, `manifest` y `open` de `provisioning_contract` fueron emitidos. Open se registró a las 19:57:06 Lima, antes de que la prueba aplicara y verificara RuntimeGate sobre el runtime. El listener emitió `E_INTEGRAL_STOP: FAILED`, sin método ni causa. |
| Supervisor y timeouts | El supervisor confirmó `Critical or unclassified JUnit failure; broker stopped` y que terminó su árbol Maven. El registro externo marcó `expired=false`, salida 1 y fin a las 19:57:11 Lima. La terminación del supervisor fue una respuesta a la señal JUnit. La evidencia no registra un timeout o expiración que originara esa señal. |
| Docker y logs PostgreSQL | Los eventos retenidos para el contenedor vinculado incluyen 13 salidas de `exec` con código 0 y, a las 19:57:22 Lima, `kill` con señal 9, `die` con 137 y `destroy`. Son posteriores al fin supervisado. El contenedor ya no existe y no quedó un log PostgreSQL separado en custodia. Extracto redactado `contract-stop-docker-events.redacted.json`, SHA-256 `95ceac1203a238820f4819b46c85c03dc7602aa9cd936f6695fd5db5906e69b7`. |

La causa inicial queda indeterminada. Los artefactos no permiten separar una aserción del contrato físico, un fallo posterior a la emisión de open o una incidencia de cierre. La terminación de Maven explica la falta de un reporte final, pero no prueba la causa de la señal. No se corrigió el contrato físico ni se cambió la lógica productiva.

Para repetir el contrato sin volver a perder la atribución, el listener existente emite `E_STOP_DETAIL` antes del marcador crítico en la misma escritura. Registra clase/método cuando se conocen, tipo de excepción, primer marco del proyecto y SQLSTATE validado si existe, sin mensajes, SQL ni datos de prueba. El cierre de la guarda ocurre antes del diagnóstico y el supervisor sigue leyendo el mismo marcador de parada. El destino del contrato se selecciona por el runner desde el valor fijo del nuevo scope; el contrato, sus aserciones, Flyway, V1–V18, D.4 y la política de continuidad conservan su comportamiento.

| Criterio | Estado y validación pendiente del lote |
|---|---|
| E01 | Parcial. `provisioning_contract_retry` deberá completar firma física, historia, GUC, vacío y ownership. La evidencia de contexto/Hibernate se conserva. |
| E02 | Acreditado en §43. Los diez V17, negativos y rollback no se repiten. |
| E03–E04 | Parciales. Repetir el contrato de bootstrap, no-op, negativos y privilegios. Los recibos anteriores conservan la evidencia de las emisiones y del fixture cotejado. |
| E05 | Main positivo y negativo acreditados. Quedan los negativos de RuntimeGate en el contrato V18. |
| E06 | Parcial. Contrato de auditoría de 19 tablas y pendientes `StandardSessionIntegrationTest` y `UserListingIntegrationTest`. Se preservan guías, vistas, consentimiento y TEXT. |
| E07 | Cobertura incremental de modalidades acreditada. La corrección TEXT pasó su validación dinámica y no se repite en este lote. |
| E08 | Parcial. Concurrencia y unicidad del aviso en `ReportingIntegrationTest`. Se preserva la evidencia de idempotencia, admisión, guía, vista y aceptación. |
| E09 | Parcial. Reporting y dos clases de consultas operativas, tipos y relaciones del contrato. Los históricos quedan fuera. |

El lote único contiene `EProvisioningContractIT` (un destino), `StandardSessionIntegrationTest` y `UserListingIntegrationTest` (uno cada una), `ReportingIntegrationTest` (11), `OperationalAnalysisDatasetIntegrationTest` (5) y `OperationalAnalysisQueryIntegrationTest` (6). El inventario exacto es el de los 24 destinos que no iniciaron en §43 más el identificador nuevo `provisioning_contract_retry`, distinto del destino consumido. Si el contrato se detiene, se mantienen la parada inmediata, la evidencia por destino y la continuidad solo para fallos funcionales clasificados con cierre seguro.

Pasaron la compilación Maven offline, 14 pruebas puras pertinentes de listener/readiness y 125 comprobaciones puras del broker. El caso nuevo verifica que solo se conserve metadato, que el diagnóstico preceda a la señal y que el siguiente destino quede bloqueado. Se verificó la sintaxis de 13 scripts PowerShell y `git diff --check`. SHA-256 del log `backend/target/e-contract-remainder-pure.log` `79f48407a764c00bb056eb306ea944cea70e99eeba31cb4374e29e37b291566c`.

**Sobre E_GROUPED pendiente de aprobación.** ID `E01E-5d2a38be058c47b1a359`, SHA-256 `aebd2264816ab4516045ccac35ef15644255231ec655fbcff6102e5f7725e842`, run `e01e_1587dae8b2f94f2a`, vigente desde 19/12/2026 20:06:34 hasta 20/12/2026 04:06:34, hora de Lima. **25 destinos V18 nuevos**, cero V17, máximo 75 recibos. PostgreSQL 16 local en `127.0.0.1:55433`; se verificó el enlace exclusivo en el host sin iniciar contenedores.

- Scope `C:\Users\HP\AppData\Local\Temp\identipat-e01e_1587dae8b2f94f2a\scope.draft.json`, fixture externo `C:\Users\HP\AppData\Local\Temp\identipat-grouped-fixture-5c9f915f1fb54df0b08bb9f26d7a9f62.json` con SHA-256 `f79bf81a92c315b3844eee6d057086dedf693dd46a1f942aaaaae81e9b184dab`, y raíces externas nuevas y vacías.
- Huella de backend `150852ee1c3b35f6fbfdb48e1145cfbaee788cf0d787803f7439b271ee76a5cc`, listener con diagnóstico `b4de0f37435e3fe8a1d455166ed8fd588dab62d188fb5c8a4cdd4ceeb06f6fc3` y runner `6d972453009f002176603801285fbf7eb088272ad78ce904451e366292daa8de`. El sobre fija selector, identificador del contrato e inventario. Las demás herramientas y fuentes conservan los controles vinculados.

F2-BD-01E sigue **PARCIAL**. El lote requiere aprobación expresa de su ID y SHA-256. La regresión integral final y los históricos conservan sus alcances separados. No se inició ninguna operación dinámica ni un piloto de diagnóstico aparte.

## 45. Resultado del lote de cierre y localización del fallo de catálogo

El sobre `E01E-5d2a38be058c47b1a359`, SHA-256 `aebd2264816ab4516045ccac35ef15644255231ec655fbcff6102e5f7725e842`, se ejecutó una vez el 19/12/2026 de 20:19:36 a 20:20:46, hora de Lima. El preflight confirmó vigencia, huellas del listener y fuentes, selector e inventario de 25 V18, fixture, custodia nueva, imagen PostgreSQL 16 local y enlace exclusivo `127.0.0.1:55433`. Se verificaron al cierre las fuentes vinculadas, baseline y migraciones. El supervisor terminó con código 1 antes del vencimiento. El sobre está consumido.

Se inició solo `provisioning_contract_retry`. Se conciliaron los **tres recibos target, manifest y open** con observaciones, digests, documentos, identidad, operación y OID. Los otros 24 destinos **no iniciaron**. La JVM emitió la señal crítica y el supervisor detuvo la emisión. No se generó XML Surefire fresco. Ninguna prueba se sumó a los éxitos acreditados. La publicación Docker y el listener desaparecieron y el puerto quedó libre.

**Diagnóstico acreditado.** El listener redactado identificó `EProvisioningContractIT#approvedConstraintKeysActionsAndIndexOrderMatchPhysicalCatalog`, `AssertionFailedError` en la línea 462. Se compara la lista de columnas locales de `pg_constraint.conkey`, unida a `pg_attribute` en orden, con la cuarta columna de `v18-constraint-definitions.tsv`. La aserción se produjo después del inicio de la clase y del setup de aprovisionamiento, durante la lectura del catálogo. El supervisor respondió a esa aserción no clasificada; la terminación posterior del contenedor no es evidencia de un fallo previo de infraestructura. La repetición localiza la comparación que no pudo atribuirse a un método en §43, sin convertir esa inferencia retrospectiva en un resultado Surefire de la corrida anterior.

**Hipótesis del desajuste.** La primera fila de la firma independiente define `CK_ACEPTACION_TERMINOS_01` como CHECK sobre `CH_HASH_CONTENIDO_ACEPTADO` y deja vacía la columna de clave local. La prueba aplica la comparación ordenada de columnas también a CHECK. PostgreSQL documenta `conkey` como lista de columnas de restricciones de tabla, incluidas las columnas que puede referenciar un CHECK. Es coherente con la aserción registrada y apunta a la interpretación del campo de la firma para CHECK. El listener no imprime el nombre concreto de la restricción ni los valores esperado/observado y Surefire no cerró su informe. Ninguna discrepancia física de V18 quedó demostrada. [Catálogo `pg_constraint` de PostgreSQL 16](https://www.postgresql.org/docs/16/catalog-pg-constraint.html).

| Evidencia de `e01e_1587dae8b2f94f2a` | SHA-256 |
|---|---|
| `integral-reconciliation.json` | `accf3503ec45a1599b07442fd5e8b7ade5c6924a1fc25a4764f37fd828ff542b` |
| `contract-local-key-failure.json` | `5da42dca74988236be28e59e9de4725a55159db39a1c911685a77034eb0431d1` |
| `maven.stderr.private.log` | `d0e3013e73c877f9ee841de7837feb4ede022d558c420152916d743f6ce30fcd` |

### Matriz consolidada de cierre

| Criterio | Estado vigente y pendiente efectivo |
|---|---|
| E01 / E-V03 | Parcial. Cadena V1–V18 y contexto Hibernate acreditados en corridas anteriores. El contrato físico se detuvo al cotejar columnas locales; quedan las verificaciones de firma, CHECK, GUC y catálogo que requieren ese resultado. |
| E02 / E-V04 | Acreditado en §43. Los diez V17, negativos y rollback tardío no se repitieron. |
| E03 / E-V05 | Parcial. Bootstrap y fixture cotejados antes del open. Queda el resultado completo del contrato de contenido, negativos y no-op de secuencias. |
| E04 / E-V06 | Parcial. Se emitió open y el caso del contrato accedió al catálogo con runtime. Quedan el informe y las aserciones de matriz ACL y negativos del contrato. |
| E05 / E-V07 | Parcial. Main real positivo y negativo acreditados en §43. Queda evidencia del conjunto de negativos de RuntimeGate que comparte la clase de contrato. |
| E06 / E-V08 | Parcial. Se conservan admisión, TEXT, guías, vistas y consentimiento. Quedan contrato de auditoría y `StandardSessionIntegrationTest` y `UserListingIntegrationTest`. |
| E07 / E-V09 | Verificaciones funcionales por modalidad acreditadas en cobertura incremental. El flujo TEXT corregido y los seis casos pendientes pasaron en §43. La regresión final conserva su alcance separado. |
| E08 / E-V10 | Parcial. Se preservan idempotencia, admisión, leases, `SKIP LOCKED`, guías, vistas y aceptación. Queda concurrencia del aviso en `ReportingIntegrationTest`. |
| E09 / E-V11 | Parcial. Se preserva evidencia de retención PDF/IMAGE y compatibilidad V10 en V18. Quedan `ReportingIntegrationTest`, `OperationalAnalysisDatasetIntegrationTest`, `OperationalAnalysisQueryIntegrationTest` y las comprobaciones de tipos y FK/cascade del contrato. Los históricos siguen excluidos. |

E-V01 pasó para el sobre. E-V02 concilió tres de los 75 recibos previstos con la guarda crítica activa. E-V12 sigue parcial. Los 47 éxitos de §43 y los resultados previos permanecen en sus custodias originales, sin agregarlos como éxitos de este run.

### Pendientes efectivos

1. Aclarar el contrato de las columnas de CHECK en la firma independiente y corregir solo el cotejo si corresponde al formato de la expectativa, preservando las claves PK/FK/UK y la comprobación exacta de expresiones CHECK. Verificar el caso con evidencia del nombre y los campos del catálogo necesarios, sin modificar V18 para acomodar la prueba.
2. Completar `EProvisioningContractIT` en un destino nuevo y los 24 V18 que quedaron sin iniciar: sesiones, usuarios, reporting, dataset y query. Evitar repetir los casos ya acreditados si las fuentes de las que dependen siguen vigentes. Cualquier ejecución requiere un sobre nuevo y aprobación expresa.
3. Consolidar los defectos verificados y, cuando corresponda, completar la regresión integral en una línea base estable bajo otro alcance aprobado. Los históricos siguen como requisito separado de E-V11.

F2-BD-01E permanece **PARCIAL**. No se modificaron fuentes, Flyway, V1–V18, el listener ni D.4 durante esta ejecución. No se inició otra corrida ni se ejecutaron históricos.

## 46. Semántica de CHECK y sobre agrupado con el comparador corregido

La línea 462 que disparó el listener en §45 comparaba `pg_constraint.conkey` traducido a nombres de columnas con la cuarta columna del TSV para todos los tipos. El informe D.5 y la firma independiente describen las claves ordenadas y la expresión CHECK como atributos distintos. En las 147 filas aprobadas, las 83 CHECK tienen vacío el campo de clave local y una expresión no vacía con el contrato de sus columnas. Las 19 PK, 31 FK y 14 UK tienen la clave local especificada. El generador estático conservado de D.5 extrae las columnas ordenadas en las ramas de claves y devuelve el campo de clave vacío en la rama CHECK mientras conserva la expresión con identificadores mapeados. Por tanto, vacío en CHECK significa atributo **no especificado** en esa firma y no exige `conkey` nulo o vacío. PostgreSQL informa las columnas involucradas en la restricción mediante `conkey`. [Catálogo `pg_constraint` de PostgreSQL 16](https://www.postgresql.org/docs/16/catalog-pg-constraint.html).

`EProvisioningContractIT` compara las claves locales ordenadas cuando la firma las especifica. La única excepción es el CHECK con campo vacío; una clave CHECK explícita se compararía exactamente. PK, FK y UK conservan igualdad exacta y orden; las FK conservan tabla y clave referenciada, acciones y MATCH. Todos conservan nombre, existencia única, tipo, estados de validación y diferimiento. Los CHECK siguen cotejándose con sus testigos de expresión y con la definición canónica obtenida de una tabla temporal construida desde la firma aprobada. Así siguen verificándose las columnas que intervienen en las expresiones. La firma conserva SHA-256 `54db924b523b19f758f21685bd60936303072a2597e52b9abca615011602a372`.

Ante una discrepancia, el comparador escribe `E_CONSTRAINT_MISMATCH` antes de que el listener active la parada. Incluye nombre de la restricción, atributo y esperado/observado como metadatos estructurales acotados o huellas SHA-256 para expresiones y otros valores fuera del formato permitido. No imprime expresiones o literales de CHECK. El listener, la clasificación y el supervisor permanecen intactos. No se ejecutó el contrato físico en esta preparación y, por tanto, la comparación corregida aún no tiene confirmación dinámica.

Pasaron Maven Wrapper `test-compile` offline y las 14 pruebas puras seleccionadas de `EPhysicalSignatureTest` y `EIntegralStopListenerTest`, incluidas la clave CHECK no especificada, la comparación exacta de una clave CHECK explícita, el orden de PK/FK/UK y la detección de definiciones distintas con diagnóstico redactado. Pasaron 125 comprobaciones puras del broker y los 13 scripts PowerShell parsearon. `git diff --check` pasó. SHA-256 del log `backend/target/e-check-contract-pure.log` `d7ac71e2f8f08e73a79c3aabfc9c2ac19db8dcbcbaaf9fce19ad95fdb917fdb2`.

| Criterio | Estado y selección pendiente |
|---|---|
| E01 | Parcial. Repetir el contrato físico y confirmar el cotejo corregido y el resto de la firma, historia y GUC. |
| E02 | Acreditado en §43. Los diez destinos V17 y el rollback tardío se preservan y se excluyen del lote. |
| E03–E04 | Parciales. Confirmar contenido, bootstrap, no-op, apertura y matriz ACL con los negativos vigentes del contrato físico. |
| E05 | Main positivo, negativo y contexto Hibernate acreditados. Quedan los negativos de RuntimeGate que ejecuta la clase de contrato. |
| E06 | Parcial. Quedan el contrato de auditoría y las clases de sesiones y usuarios. Se conservan TEXT, guías, vistas y consentimiento. |
| E07 | Cobertura incremental de las cuatro modalidades acreditada. El aviso TEXT corregido pasó en §43 y no se repite. |
| E08 | Parcial. Queda la concurrencia de aviso en reporting. Se preserva idempotencia, admisión, leases, guías, vistas y aceptación. |
| E09 | Parcial. Quedan reporting, dataset/query, tipos y FK/cascade. El alcance histórico sigue separado. |

**Sobre E_GROUPED pendiente de aprobación.** ID `E01E-5bfdc6b53c65471f95a2`, SHA-256 `8cc15ce80a740c0adc3b606470ef77b60a4f6ad7a6e919f7121659a583d7cc23`, run `e01e_42a322e8f8a64d90`, vigente desde 19/12/2026 20:38:16 hasta 20/12/2026 04:38:16, hora de Lima. **25 destinos V18 nuevos**, cero V17, máximo 75 recibos. El contrato usa `provisioning_contract_conkey`, y el lote conserva los 24 destinos sin target de §45 de sesiones, usuarios, reporting y las dos clases de consultas operativas. No se repiten los 47 métodos acreditados en §43, según se comprobó contra la custodia y el selector.

- Scope `C:\Users\HP\AppData\Local\Temp\identipat-e01e_42a322e8f8a64d90\scope.draft.json`, fixture externo `C:\Users\HP\AppData\Local\Temp\identipat-grouped-fixture-55d973e7f9de44c28b3b298a207f305d.json` con SHA-256 `f79bf81a92c315b3844eee6d057086dedf693dd46a1f942aaaaae81e9b184dab`, y raíces externas nuevas y vacías.
- PostgreSQL 16 local, imagen `sha256:f1c3376c26f2609ab9f29f71f824103fe2fcd8ee0346485cb6122a4f93df6f94`, TLS verify-full y roles D.4. El puerto `127.0.0.1:55433` pasó la comprobación de enlace exclusivo sin iniciar contenedores.
- Huella de backend `19b2b98feb8c6b3859c9c58573166ed8e8a343df84561f220719eff197a46b8e` y SHA-256 del comparador `1b17fbce59336edb45429816eb4304652c89e3851594d415d232fe64fd575d8f`. El JSON vincula el selector, identificador del nuevo contrato, herramientas y demás hashes.

V1–V18, el modelo físico, Flyway, D.4 y la evidencia anterior se preservaron. Se requiere aprobación expresa de ID y SHA-256 antes de ejecutar el lote. F2-BD-01E sigue **PARCIAL** y no se inició una corrida de diagnóstico, históricos ni una regresión integral.

## 47. Resultado del lote con el comparador corregido

El sobre `E01E-5bfdc6b53c65471f95a2`, SHA-256 `8cc15ce80a740c0adc3b606470ef77b60a4f6ad7a6e919f7121659a583d7cc23`, se ejecutó una vez el 19/12/2026 de 20:41:28 a 20:42:35, hora de Lima. El preflight verificó vigencia, entorno local, huella de las fuentes, fixture, custodia e inventario de 25 V18. La firma `v18-constraint-definitions.tsv` coincidió antes y después con SHA-256 `54db924b523b19f758f21685bd60936303072a2597e52b9abca615011602a372`. Al cierre volvieron a coincidir las fuentes vinculadas, incluida V18. El supervisor terminó con código 1 antes del vencimiento. El sobre quedó consumido.

Solo se inició `provisioning_contract_conkey`. Se conciliaron sus **tres recibos target, manifest y open** con documentos, digests, observaciones, OID y contenedor. Los 24 escenarios funcionales restantes no iniciaron. No hubo XML Surefire fresco ni casos que se puedan sumar a los éxitos anteriores. Se verificó que no quedaran publicaciones ni listeners en `127.0.0.1:55433`.

**Parada en el negativo de privilegios.** La señal redactada identifica `EProvisioningContractIT#runtimeCannotWriteInstitutionalRowsOrHistoryOrAcquireMigratorRole`, `AssertionError` en la línea 265, que abre `assertThatThrownBy` para cinco sentencias. La prueba exigía una excepción en cada intento. La línea registrada no identifica la sentencia concreta, el SQLSTATE ni el efecto sobre la ACL. JUnit emitió `E_INTEGRAL_STOP: FAILED` y el supervisor detuvo Maven y el broker conforme a la política. Docker registró kill y salida 137 en el segundo de la parada y destrucción posterior. No quedó señal de timeout o expiración.

**Hipótesis acotada.** Una de las cinco sondas intenta conceder SELECT a PUBLIC. PostgreSQL documenta que un rol no propietario con algún privilegio puede recibir una advertencia al intentar conceder un permiso para el que no tiene opción de concesión. Ese comportamiento podría hacer fallar la expectativa de excepción sin alterar privilegios. No se capturó una advertencia ni se comprobó el estado posterior para esa sonda. La hipótesis no acredita que esa fuera la sentencia ni que hubiera una concesión. La evidencia conserva el resultado como fallo no clasificado del test, con ACL efectiva de la sonda pendiente de comprobación. [PostgreSQL 16, notas de `GRANT`](https://www.postgresql.org/docs/16/sql-grant.html#SQL-GRANT-NOTES).

No se emitió `E_CONSTRAINT_MISMATCH` en esta corrida. El punto de parada fue distinto al `conkey` observado en §45, pero la ausencia de un XML completo impide dar por aprobadas las verificaciones de la firma física en esta ejecución.

| Evidencia privada del run `e01e_42a322e8f8a64d90` | SHA-256 |
|---|---|
| `integral-reconciliation.json` | `51238970998319f069c165f3faa6d80493e6260956a3d770ada51b56f4f26bae` |
| `contract-runtime-negative-stop.json` | `efd2d885f9bc8611b92755cd93cd7dd5d92784bfd7466ede2570c33a5042b09e` |

### Matriz consolidada de cumplimiento

| Criterio | Estado y evidencia | Pendiente efectivo |
|---|---|---|
| E01 / E-V03 | Parcial. Cadena V1–V18 y contexto Hibernate acreditados anteriormente. TSV íntegro y sin discrepancia de `conkey` registrada en este intento. | XML íntegro del contrato físico con firma, historia, CHECK, claves e índices y seis GUC. |
| E02 / E-V04 | Acreditado en §43 con los diez casos V17 y rollback tardío. | Preservar la evidencia con su línea base. |
| E03 / E-V05 | Parcial. Bootstrap y fixture cotejados mediante el nuevo open, además de los recibos previos. | Resultado completo del contrato con negativos y no-op de secuencias. |
| E04 / E-V06 | Parcial. Nueva apertura conciliada y parada localizada en la prueba negativa del rol runtime. | Identificar la sonda y su resultado real mediante SQLSTATE, advertencias y estado de ACL cuando corresponda. Completar la matriz de privilegios y rechazos. |
| E05 / E-V07 | Parcial. Main positivo, negativo e Hibernate acreditados en §43. | Negativos de RuntimeGate que forman parte del contrato sin XML íntegro. |
| E06 / E-V08 | Parcial. Permanece la evidencia de TEXT, admisión, guías, vistas y consentimiento. | Contrato de escritores y `StandardSessionIntegrationTest` y `UserListingIntegrationTest`. |
| E07 / E-V09 | Cobertura funcional incremental acreditada en las corridas previas, incluida la verificación del aviso de TEXT en §43. | Regresión final separada. |
| E08 / E-V10 | Parcial. Permanecen las pruebas acreditadas de idempotencia, admisión, leases, concurrencia de guías, primera vista y aceptación. | Concurrencia de avisos en `ReportingIntegrationTest`. |
| E09 / E-V11 | Parcial. Se conserva retención PDF/IMAGE y compatibilidad de resultado V10 sobre V18. | Reporting, dataset/query, historia, CSV, tipos y FK/cascade del contrato. Históricos separados. |

E-V01 pasó en este sobre. E-V02 concilió tres de 75 recibos previstos y no hubo emisión posterior a la parada. E-V12 sigue parcial. No se combinaron XML de corridas diferentes ni se sustituyó el reporte incompleto por inferencias. Se conservan los 47 éxitos y 103 recibos de §43, los éxitos de §41 y la evidencia focalizada de §39 en sus custodias.

### Pendientes efectivos

1. Atribuir la aserción de E04 a la sonda concreta y comprobar su efecto real sin debilitar la política D.4. Si se verifica el comportamiento documentado de advertencia sin concesión, el criterio de la prueba debe seguir exigiendo que no se amplíe la ACL. No se aplicó una corrección ni se preparó otra corrida en esta ejecución.
2. Completar el contrato con evidencia íntegra en un destino nuevo y los 24 V18 sin iniciar: sesiones, usuarios, reporting, dataset y query. Conservar las validaciones acreditadas si su línea base no se ve afectada. Se requiere nueva autorización antes de operar.
3. Cerrar los criterios restantes y conciliar la regresión final bajo otra aprobación. Los históricos permanecen pendientes con alcance separado.

F2-BD-01E sigue **PARCIAL**. No se modificaron V1–V18, el comparador, la firma, Flyway ni las guardas de seguridad en esta corrida. No se inició otra corrida, históricos ni regresión integral.

## 48. Diagnóstico acotado de los negativos E04 y nuevo sobre agrupado

La evidencia de §47 localiza el fallo en la aserción común de cinco sondas y no identifica la sentencia que lo disparó. La revisión estática confirmó un defecto en esa expectativa común: PostgreSQL puede completar `GRANT` con la advertencia `01007` si el rol posee derechos sobre el objeto pero carece de opción de concesión. La advertencia no concede el permiso solicitado. No hay evidencia de que esa fuera la sentencia fallida en §47 ni de un privilegio excesivo real. Se preservan la matriz D.4, los XML y recibos previos, incluida la evidencia de 47 éxitos de §43. [PostgreSQL 16, notas de GRANT](https://www.postgresql.org/docs/16/sql-grant.html#SQL-GRANT-NOTES) · [Códigos de estado](https://www.postgresql.org/docs/16/errcodes-appendix.html).

| Identificador | Operación y objeto | Contrato D.4 y expectativa de la sonda |
|---|---|---|
| `RESULT_UPDATE` | UPDATE de `TT_RESULTADO_ANALISIS.JS_RESULTADO` | Runtime tiene SELECT e INSERT. UPDATE debe fallar con `42501`. `WHERE false` evita modificar filas sin omitir la comprobación de permiso. Se usa una constante para no depender de SELECT sobre la expresión asignada. |
| `LEGAL_HISTORY_DELETE` | DELETE de `TH_DOCUMENTO_LEGAL` | Runtime tiene SELECT e INSERT. DELETE debe fallar con `42501`, aunque el predicado descarte todas las filas. |
| `FLYWAY_HISTORY_UPDATE` | UPDATE del checksum en `public.flyway_schema_history` | La historia es de solo lectura para runtime. UPDATE debe fallar con `42501`, con asignación constante y predicado que impide tocar filas. |
| `MIGRATOR_ROLE` | SET LOCAL ROLE a `d5_migrator` | Runtime carece de membresía y de opción SET. Se exige `42501`; un cambio inesperado queda confinado a la transacción y termina con el rollback. |
| `PUBLIC_GRANT` | GRANT SELECT a PUBLIC sobre `TM_USUARIO` | Runtime tiene acceso DML ordinario y carece de opción de concesión; PUBLIC no debe poder leer. Se admite una denegación `42501` o la advertencia específica `01007` solo con las garantías de ACL establecidas. Un GRANT silencioso o una concesión real produce fallo. |

Las tres sondas DML verifican autorización de sentencia, no cambios de filas. SET LOCAL ROLE prueba la opción de asumir el rol sin dejar identidad persistente en la sesión. Cada sonda abre una conexión dedicada por TLS, verifica identidad runtime, rol y OID con `DbIdentity`, activa una transacción local y ejecuta rollback en `finally`. Ninguna sonda confirma una transacción. Para GRANT se registra SELECT de runtime, opción de concesión y SELECT de PUBLIC a nivel tabla/columna. Se consulta antes, antes del rollback si el servidor completó la sentencia y después del rollback. Si aparece una concesión durante la transacción, el resultado falla aun cuando el rollback restaure la ACL. Ante un resultado de infraestructura inesperado, se conserva la parada crítica. [PostgreSQL 16, UPDATE](https://www.postgresql.org/docs/16/sql-update.html) · [DELETE](https://www.postgresql.org/docs/16/sql-delete.html) · [SET ROLE](https://www.postgresql.org/docs/16/sql-set-role.html) · [Funciones de privilegios](https://www.postgresql.org/docs/16/functions-info.html#FUNCTIONS-INFO-ACCESS).

`E_ACL_PROBE` escribe identificador, operación, objeto y esperado antes de ejecutar, y registra resultado y SQLSTATE al recibir la respuesta, antes de las aserciones que pueden cerrar el lote. También registra los estados booleanos de ACL y la confirmación de rollback. Los mensajes excluyen credenciales y SQL arbitrario. Se conserva el listener redactado sin cambios. No se modificaron el modelo, V1–V18, Flyway, la firma TSV, la matriz ACL ni D.4.

Pasaron `test-compile` Maven offline y 19 verificaciones puras de `EPhysicalSignatureTest`, `EIntegralStopListenerTest` y `PrivilegePlanTest`, sin fallos ni errores. Incluyen rechazo de SQLSTATE distinto de `42501`, rechazo de cambio de rol exitoso, reconocimiento de `01007` con ACL íntegra y detección de una concesión inesperada incluso con rollback correcto. Pasaron 125 comprobaciones puras del broker y la sintaxis de 13 scripts PowerShell. SHA-256 del log local `backend/target/e-acl-contract-pure.log` `b85fb1e1bd7cc6b12115f5e6c7fda4e1f4771c4e75a4449f3730143c1b8f68e7`.

| Criterio | Estado tras la revisión pura |
|---|---|
| E01, E03 y E04 | Parciales. El contrato V18 nuevo incluye el cotejo físico corregido, bootstrap y las cinco sondas redactadas. No se adjudica el origen dinámico de §47 antes de ejecutarlas. |
| E02 y E07 | Acreditados en su cobertura previa, incluidos E02 en §43 y el flujo TEXT corregido. El lote no los repite. |
| E05 y E06 | Main y flujos anteriores acreditados según §47. Quedan negativos del contrato y las integraciones pendientes de sesiones y usuarios. |
| E08 y E09 | Se preservan idempotencia, concurrencia ya comprobada, retención y modalidades. Quedan reporting, dataset/query, verificaciones del contrato y el tramo histórico separado. |

**Sobre E_GROUPED pendiente de aprobación.** ID `E01E-74056912654e490097ad`, SHA-256 `a290ac33ac2c7bcdf5fd06fa46756e644b3c8a5b3ab80319f924c3d2f295580a`, run `e01e_6b077911d10a4842`. Vigente desde 19/12/2026 20:51:03 hasta 20/12/2026 04:51:03, hora de Lima. **25 destinos V18 nuevos**, cero V17, máximo 75 recibos. Incluye `provisioning_contract_acl` y los 24 destinos que no iniciaron en §47. Es un solo lote con seis clases. PostgreSQL 16 local, `127.0.0.1:55433`, puerto comprobado mediante enlace exclusivo del host.

- Scope `C:\Users\HP\AppData\Local\Temp\identipat-e01e_6b077911d10a4842\scope.draft.json` y fixture externo `C:\Users\HP\AppData\Local\Temp\identipat-grouped-fixture-79b72373f13344f180f6d4dcadd73a18.json`, SHA-256 `f79bf81a92c315b3844eee6d057086dedf693dd46a1f942aaaaae81e9b184dab`. Custodia nueva sin recibos ni autorizaciones emitidas.
- Huella de backend `9d6f7955a3e936a82f5215350f347a129c92a3431091b9d47278ad0dac7797a7`; SHA-256 del test de contrato `3e342781403862aaec301728db84dbb89d65a9e1d4c3abb4aad1cdafd819ddb1`; el JSON vincula selector, herramientas, imagen y demás hashes.

F2-BD-01E sigue **PARCIAL**. Se requiere aprobación expresa del ID y SHA-256. No se ejecutaron operaciones dinámicas, diagnóstico separado, históricos ni regresión integral.

## 49. Resultado del lote E04 y pendientes de sesiones y usuarios

El sobre `E01E-74056912654e490097ad`, SHA-256 `a290ac33ac2c7bcdf5fd06fa46756e644b3c8a5b3ab80319f924c3d2f295580a`, se ejecutó una vez el 19/12/2026 de 20:53:23 a 21:08:17, hora de Lima. El preflight verificó vigencia, alcance de 25 V18, selector, fuentes, fixture, custodia, imagen PostgreSQL 16 y enlace exclusivo `127.0.0.1:55433`. El supervisor terminó con código 1 antes del vencimiento. Verificados al cierre los hashes de fuentes vinculadas, migraciones y firma TSV.

Se iniciaron **24 destinos V18**, todos con target, manifest y open. Se conciliaron **72 recibos** con documentos, digests, observaciones, identidades, operaciones y OID. `standard_session` completó los recibos, pero su clase quedó sin XML fresco. `user_listing` no inició. El puerto quedó sin publicación Docker ni listener y el sobre está consumido.

| Clase con XML fresco | Resultado | SHA-256 |
|---|---:|---|
| `EProvisioningContractIT` | 15/15 | `b2831013b82bcf3608203f9a4a2fab1be3f535aefcf3208b45d042815bb9c2bc` |
| `OperationalAnalysisDatasetIntegrationTest` | 5/5 | `9f99e7c5620f21fc0a59aa620fdce4bc16578ba1d292ef7f0d956294e854001c` |
| `OperationalAnalysisQueryIntegrationTest` | 6/6 | `5e66c7820f9637d0d2766f162494b79c65b5ecc062f22cfba2bafc6b2d692180` |
| `ReportingIntegrationTest` | 11/11 | `263ed93f85140f705c7035a6d43f7b5b5866861a1ce60540ce6c4fda0f0cf0fc` |

Los cuatro XML íntegros acreditan **37 casos exitosos**, sin fallos, errores ni omitidos registrados en esos XML. La parada posterior de sesión se acredita separadamente mediante el listener. Ningún método de sesión se suma a los éxitos de esta corrida.

**E04 acreditado dentro de la transacción.** Las sondas `RESULT_UPDATE`, `LEGAL_HISTORY_DELETE`, `FLYWAY_HISTORY_UPDATE` y `MIGRATOR_ROLE` devolvieron `42501` y registraron rollback. `PUBLIC_GRANT` devolvió el aviso `01007` sin advertencias adicionales. La línea 16 del registro `E_ACL_PROBE` muestra, después del intento y **antes del rollback**, `runtimeSelect=true grantOption=false publicSelect=false`. La línea 17 confirma el rollback y la 18 conserva los mismos valores. Esto demuestra ausencia de concesión a PUBLIC sin depender del efecto del rollback. El XML acredita además el resto de las pruebas de privilegios y el contrato físico, incluido el comparador de CHECK corregido.

**Parada en TTL de sesión estándar.** El listener identificó `StandardSessionIntegrationTest#tokenIsHmacProtectedAndTtlsAndRenewalRespectAbsoluteLimit`, `AssertionFailedError` en la línea 172. La prueba exige una diferencia exacta de 30 minutos entre `createdAt` y `expiresAt` persistidos. La duración observada no quedó registrada y el XML de la clase no se emitió. En el código productivo se calcula la expiración con una lectura de `clock.instant()` y el sello INS toma otra lectura para `createdAt`; esa separación es una explicación consistente que aún debe verificarse con una prueba determinista. No se acreditó ningún fallo del HMAC o del límite absoluto ni se modificó el reloj o la política de TTL.

| Evidencia de custodia `e01e_6b077911d10a4842` | SHA-256 |
|---|---|
| `integral-reconciliation.json` | `d21e172f037adb04418f4567af94e29c2bd16eced48aea4a47704a8c7931859f` |
| `e04-acl-probe-evidence.json` | `ddd8a0ed20c317dce6c76c3308f0c47b586c966ad2bef25a8ba5724ce1b81a5f` |
| `standard-session-ttl-stop.json` | `fbaffbf737a064705198338097a01ca57d953b0fafcaa7f1dda4b505006f36ea` |
| `grouped-case-classification.json` | `d62cdf66e20ce8953d1e20a65567b47f7fd9451c99173971e4f6fa87a3a46fef` |

| Criterio | Estado consolidado |
|---|---|
| E01 / E-V03 | Acreditado en cobertura acumulada. Firma física, historia, claves, CHECK, índices y dos secuencias del contrato en este run, más contexto de aplicación e Hibernate de §43. |
| E02 / E-V04 | Acreditado en §43. Diez V17 y rollback tardío, sin repetición. |
| E03 / E-V05 | Acreditado con el contrato actual, incluidos contenido institucional, bootstrap, negativos y no-op, y los recibos de apertura. |
| E04 / E-V06 | Acreditado con el contrato actual. Matriz, aislamiento de roles, negativos de apertura y sondas, incluida verificación de PUBLIC antes del rollback. |
| E05 / E-V07 | Acreditado con los negativos de RuntimeGate del contrato actual y los main positivo/negativo de §43. |
| E06 / E-V08 | Parcial. El contrato acreditó escritores, columnas y negativos de auditoría. Se conservan TEXT, guías, vistas y consentimiento de §43. Falta completar sesiones y usuarios. |
| E07 / E-V09 | Acreditado en las corridas respectivas. Se conservan cuatro modalidades, TEXT corregido y reportes de este lote. |
| E08 / E-V10 | Acreditado en cobertura acumulada. Se conservan admisión, idempotencia, leases y concurrencia de guías, vistas y términos. Pasaron concurrencia de avisos y vínculo histórico en reportes de este lote. |
| E09 / E-V11 | Parcial por el alcance histórico separado. Pasaron 22 casos de reporting, dataset y consultas, con catálogo físico acreditado en este lote. Los cinco históricos siguen pendientes de su autorización. |

E-V01 quedó conforme para este sobre. E-V02 concilió 72 de los 75 recibos posibles y preservó el cierre de la guarda. E-V12 permanece parcial hasta completar métodos pendientes y conciliar la regresión de cierre en una línea base estable. Los resultados anteriores permanecen vinculados a sus propias corridas.

### Pendientes efectivos de cierre

1. Diagnosticar y corregir, previa autorización, la discrepancia entre la fecha de creación auditada y el cálculo de TTL de sesión estándar, sin relajar las verificaciones de HMAC, expiración ni límite absoluto.
2. Completar `StandardSessionIntegrationTest` en un destino nuevo y ejecutar `UserListingIntegrationTest`, que quedó sin iniciar. El contrato físico, E04 y las tres clases de reporting y consultas ya acreditados no requieren otra repetición dirigida mientras su evidencia siga vigente.
3. Conciliar la regresión final en una línea base estable y ejecutar los cinco históricos en su alcance independiente si se autorizan. No se preparó ni inició otra corrida.

F2-BD-01E queda **PARCIAL**. Las fuentes, V1–V18, Flyway, la matriz ACL, la firma TSV y las guardas D.4 conservaron su integridad. No se ejecutaron históricos ni regresión integral.

## 50. Corrección del TTL de sesión y alcance agrupado restante

### Diagnóstico y verificación pura

El perfil `test` configura `standard-session.inactivity-timeout` en `30m` y `absolute-timeout` en `8h`. La aserción de §49 mide la duración entre `createdAt` y `expiresAt` después de recuperar el registro por su hash. La firma `v18-columns.tsv` confirma que `DT_FECHA_INS`, `DT_ULTIMA_ACTIVIDAD`, `DT_FECHA_EXPIRACION` y `DT_EXPIRACION_ABSOLUTA` son `timestamp with time zone`, con resolución de microsegundos en PostgreSQL 16. [Tipos de fecha y hora de PostgreSQL 16](https://www.postgresql.org/docs/16/datatype-datetime.html)

La creación calculaba actividad y expiración con una lectura de `clock.instant()`. Más tarde, `AuditValuesFactory` hacía otra lectura y la truncaba a microsegundos para el sello que `StandardSession` persiste en `DT_FECHA_INS`. Es un defecto funcional de la referencia temporal. La prueba determinista con el adaptador JPA real y un reloj que devuelve instantes sucesivos reprodujo `PT29M59.999655789S` frente a `PT30M` antes de aplicar la corrección. Es una medición pura. La duración exacta del fallo dinámico sigue indeterminada porque el registro de parada no conservó los valores y la clase no generó un XML completo.

`StandardSessionService` aplica una vez la auditoría de inserción en el punto donde antes leía el reloj. Usa su `createdAt` para la actividad inicial, el cierre por rotación y el cálculo de ambos vencimientos. Mantiene el tope absoluto de la expiración por inactividad y la renovación existente. Las aserciones de integración conservan la igualdad exacta e incluyen ambas duraciones en caso de discrepancia. La prueba pura verifica ambas duraciones, la misma fecha para creación y actividad inicial y una única lectura del reloj en la creación sin rotación.

Maven offline recompiló y ejecutó **23 pruebas puras** de servicio, resolver y controlador de sesión. Pasaron las 23 sin omisiones. Pasaron **125 decisiones puras del broker** y el análisis sintáctico de 13 scripts. `git diff --check` quedó conforme. Los logs `backend/target/e-session-ttl-reproduction-pure.log` y `backend/target/e-session-ttl-pure.log` tienen SHA-256 `cd8eff8957234280d26cbc8f3c62e130c3900312a4b0594e6edf78f7c6f451ba` y `1ee5412193a278ac1f91080ee7039bd8ffa099ea84037c63ad2e1c26791cf6eb`, respectivamente.

### Conciliación de evidencias y matriz E01–E09

Los hashes de los registros de conciliación, clasificación, E04 y parada de §49 se verificaron antes de preparar el borrador. Se conservan **37 pruebas acreditadas**, 24 aperturas y 72 recibos del lote consumido. Las cuatro clases con XML completo quedan excluidas del selector nuevo. `standard_session` tuvo apertura pero no completó su clase y queda consumido. `user_listing` nunca inició. Cada clase pendiente comparte un único destino V18 por clase.

| Criterio | Estado consolidado |
|---|---|
| E01 / E-V03 | Acreditado. Contrato físico de §49 y evidencia de contexto e Hibernate de §43. |
| E02 / E-V04 | Acreditado en §43. Diez V17 y rollback tardío. |
| E03 / E-V05 | Acreditado. Contenido institucional, bootstrap, casos negativos y no-op del contrato de §49. |
| E04 / E-V06 | Acreditado en §49. ACL, roles y sondas. Se verificó la ausencia de concesión a PUBLIC antes del rollback. |
| E05 / E-V07 | Acreditado. Negativos RuntimeGate de §49 y main positivo y negativo de §43. |
| E06 / E-V08 | Parcial. Se conserva la evidencia de auditoría, TEXT, guías, vistas y consentimiento. Pendientes las integraciones de sesiones y usuarios. |
| E07 / E-V09 | Acreditado. Cuatro modalidades, TEXT corregido y reporting de §49. |
| E08 / E-V10 | Acreditado. Admisión, idempotencia, leases y concurrencia de guías, vistas, términos, avisos y vínculo histórico de reportes. |
| E09 / E-V11 | Acreditado en el tramo de catálogo, reporting, dataset y consultas de §49. Los cinco históricos siguen pendientes bajo alcance separado. |

E-V01 y E-V02 de la nueva ejecución quedarán sujetos al preflight y a la conciliación posterior. E-V12 permanece pendiente bajo la política de cierre aprobada.

### Sobre pendiente de aprobación

**`E_GROUPED` `E01E-b79c6558b19d4c6b874b`**, SHA-256 `fc461bcf3f59bdde1d7916fb76457eda554d2541092a67f9b95b10620a9f6021`, run `e01e_329e3bbbe4d84a4c`. Vigente desde 19/12/2026 21:19:10 hasta 20/12/2026 05:19:10, hora de Lima. PostgreSQL 16 local en `127.0.0.1:55433`. Se verificaron el contexto `desktop-linux`, la imagen aprobada local, la ausencia de publicaciones y el enlace exclusivo del puerto en el host. El preflight de este borrador no creó contenedores.

| Destino | Clase | Motivo |
|---|---|---|
| `standard_session_ttl` | `StandardSessionIntegrationTest` | Repetición de la clase incompleta y verificación del TTL corregido con persistencia. |
| `user_listing` | `UserListingIntegrationTest` | Validaciones de listado y exportación pendientes del lote anterior. Base, OID y custodia nuevos. |

El selector fijo autoriza **dos V18**, cero V17 y un máximo de seis recibos. El broker distingue el nombre sintético de la repetición del destino consumido y rechaza los escenarios del lote cerrado. Se mantiene la continuidad ante fallos funcionales clasificados con aislamiento y la parada global ante un fallo crítico, desconocido o un vencimiento. V1–V18, Flyway, la matriz ACL, la firma de restricciones y las guardas D.4 conservan su integridad.

- Scope externo `C:\Users\HP\AppData\Local\Temp\identipat-e01e_329e3bbbe4d84a4c\scope.draft.json`. Raíces nuevas `approvals`, `digests`, `secrets`, `receipts` y `evidence`, sin archivos de emisión.
- Fixture externo `C:\Users\HP\AppData\Local\Temp\identipat-grouped-fixture-6adcbe063f45498d84a65bb5526c0cce.json`, SHA-256 `f79bf81a92c315b3844eee6d057086dedf693dd46a1f942aaaaae81e9b184dab`.
- Imagen `sha256:f1c3376c26f2609ab9f29f71f824103fe2fcd8ee0346485cb6122a4f93df6f94` y huella SHA-256 de fuentes `e541716ba401d827cb62abe9b370a0d3e82fab8e9f27be3c000d581da7680639`. SHA-256 de `StandardSessionService.java` `2fcd6603bf067f50ae16e5eae284300b1eadf085536b306f7391aef97a6b69cc` y de `StandardSessionIntegrationTest.java` `c8ddb4952043d053174e8cbfad879e6fad7372e7bc33fe80676ad97636ff9460`. Los hashes de herramientas y demás fuentes vinculadas constan en el sobre.

**F2-BD-01E sigue parcial.** La ejecución requiere aprobación explícita de este ID y SHA-256. En esta revisión solo se ejecutaron verificaciones puras.

## 51. Ejecución del lote de sesiones y usuarios

El sobre `E01E-b79c6558b19d4c6b874b` con SHA-256 `fc461bcf3f59bdde1d7916fb76457eda554d2541092a67f9b95b10620a9f6021` se ejecutó una vez el 19/12/2026, de 21:24:41 a 21:26:12, hora de Lima. El preflight verificó vigencia, alcance exacto, alcance sin consumo previo, HEAD D.5, fuentes y herramientas vinculadas, fixture, custodia, firma TSV y V1–V18. Se comprobó el motor Linux local de Docker Desktop 29.7.2 por su canal local, imagen PostgreSQL 16 autorizada, ausencia de publicaciones en el puerto y enlace exclusivo en `127.0.0.1:55433`. Los hashes de conciliación, clasificación, E04 y parada de §49 coincidieron antes de iniciar.

| Destino | Aprovisionamiento y pruebas |
|---|---|
| `standard_session_ttl` | Target, manifest y open emitidos y conciliados. El caso de TTL pasó. La clase de sesiones quedó incompleta por una violación de CHECK en otro método. |
| `user_listing` | Clase no iniciada. Sin contenedor, observación target ni recibos. |

### Evidencia dinámica del TTL y causa de la parada

El nodo Surefire íntegro de `tokenIsHmacProtectedAndTtlsAndRenewalRespectAbsoluteLimit` acredita ambos TTL exactos sobre los valores recuperados de PostgreSQL. `Duration.between(createdAt, expiresAt)` fue **`PT30M`** y `Duration.between(createdAt, absoluteExpiresAt)` fue **`PT8H`**, según las dos aserciones de igualdad del método. También pasaron sus verificaciones de HMAC y de renovación limitada por el vencimiento absoluto. La evidencia por caso preserva cuatro nodos completos exitosos, incluido el TTL. El XML de clase quedó truncado durante la parada. El resumen textual fresco registra 12 pruebas, 0 fallos de aserción, 1 error y 0 omitidas. Ese resumen se conserva como diagnóstico de Maven y el resultado de clase sigue incompleto.

El fallo raíz se produjo en `missingInvalidExpiredAndInactiveSessionsReturn401AndAreInvalidated` al ejecutar `saveAndFlush` en la línea 338. La cadena de excepciones es `DataIntegrityViolationException → ConstraintViolationException → PSQLException`, SQLSTATE `23514`, restricción `CK_SESION_ESTANDAR_02`. Esta restricción exige `DT_FECHA_EXPIRACION > DT_FECHA_INS`. El fixture intenta retroceder `createdAt` en una entidad ya persistida y fija la expiración en el pasado. El mapeo `updatable=false` conserva la fecha de creación que PostgreSQL ya tiene, de modo que la escritura de la expiración viola el CHECK. El error se produce en la preparación del caso, antes de la llamada HTTP con la cookie caducada. La corrección de este fixture sigue pendiente.

El listener clasificó el error como desconocido para continuidad y emitió la señal de parada global. El supervisor devolvió código 1. Se concilió **un destino V18 abierto y tres recibos** de seis posibles con observaciones, digests, identidad, operación y OID. Al cierre se verificaron los hashes de fuentes, migraciones y firma, sin publicación ni listener y sin contenedores propios restantes. El sobre quedó consumido. La evidencia anterior de 37 éxitos y 72 recibos se conserva en su custodia original.

| Evidencia privada en `e01e_329e3bbbe4d84a4c/evidence` | SHA-256 |
|---|---|
| `preflight.json` | `fbee351e71c55289e13e40820dafe1c10da43fd8ce4e64ec15cef5245534a887` |
| `supervisor.private.log` | `c19f065eca175d1a60e199ee4c84c7ac2e63b9ad53aec3de0591f52b98e02f50` |
| `integral-reconciliation.json` | `568b6fe25122132280c10af6f5a85b935437022fffe3f1011695527ebce2b023` |
| `standard-session-case-evidence.json` | `ae94d00fc31d40d578168565c5d3d109a377355ab375877feaa1f51102720d79` |
| XML Surefire parcial de sesiones | `fc3e5a77abebbc62de942639fbb8a609e5b6050ced2e2633e83d9646f0f0819a` |
| Resumen Surefire de sesiones | `3a4e38047c6d19bbe7cada367df36218898b4c49b0c6ccaa71ff3bbfefacc181` |

### Matriz consolidada y condiciones de cierre

| Criterio | Estado |
|---|---|
| E01 / E-V03 | Acreditado. V1–V18 y contrato físico de §49, más contexto e Hibernate de §43. |
| E02 / E-V04 | Acreditado en §43. Diez V17 y rollback tardío. |
| E03 / E-V05 | Acreditado. Bootstrap, contenido, casos negativos y no-op de §49. |
| E04 / E-V06 | Acreditado en §49. ACL, roles, D.4 y ausencia de concesión a PUBLIC antes del rollback. |
| E05 / E-V07 | Acreditado. RuntimeGate de §49 y main positivo y negativo de §43. |
| E06 / E-V08 | Parcial. Evidencia de auditoría previa y de ambos TTL preservada. Quedan el fixture de sesión caducada, la evidencia nominal de los casos de sesión que el XML parcial no acredita y la clase de usuarios. |
| E07 / E-V09 | Acreditado. Cuatro modalidades, TEXT corregido y reporting de §49. |
| E08 / E-V10 | Acreditado. Concurrencia, admisión, idempotencia, retención, guías, vistas, términos y avisos en la evidencia anterior. |
| E09 / E-V11 | Acreditado en catálogo, consultas, retención, tipos, dataset y reporting. Los cinco históricos siguen pendientes bajo autorización independiente. |

**F2-BD-01E permanece PARCIAL.** E-V01 pasó y E-V02 acreditó la guarda y la conciliación individual de los tres recibos emitidos. Para completar E-V08 quedan la corrección dirigida del fixture y las verificaciones de sesión y usuarios sin evidencia suficiente, con destino y autorización nuevos. E-V11 requiere el alcance histórico independiente. E-V12 requiere conciliar la regresión final y la cobertura completa en una línea base estable bajo autorización explícita. Se preservaron el código, V1–V18, Flyway, la matriz ACL y D.4. La intervención terminó tras preservar las evidencias y actualizar la matriz.

## 52. Fixture de sesión caducada y último lote pendiente de E06

### Corrección y comprobaciones puras

En §51 PostgreSQL rechazó el fixture que intentaba modificar `DT_FECHA_INS` de una sesión persistida. El mapeo JPA conserva ese campo al actualizar. La fecha de expiración quedó anterior a la creación persistida y se violó `CK_SESION_ESTANDAR_02`.

`missingInvalidExpiredAndInactiveSessionsReturn401AndAreInvalidated` ahora inserta una sesión sintética nueva con `EV18Fixtures.insertedAt` y un sello de preautenticación. El mismo instante, truncado a microsegundos y situado una hora antes de preparar el caso, fija la creación y la actividad inicial. La expiración por inactividad es creación más 30 minutos y la absoluta es creación más 8 horas. Antes de presentar la cookie al endpoint se relee la fila y se comprueba que sigue activa y que se cumple `creación = última actividad < expiración por inactividad < evaluación < expiración absoluta`. El método conserva las verificaciones de 401 e invalidación. La inmutabilidad de `createdAt`, la configuración productiva, la auditoría, V1–V18, Flyway, la matriz ACL y D.4 conservan su integridad. Se reutilizan el harness, el supervisor y las reglas del broker. Los cambios del plan agrupado se limitan al selector y al nombre del destino de sesión.

Maven offline recompiló 116 fuentes de prueba y ejecutó **23 pruebas puras** de servicio, resolver y controlador de sesión. Pasaron las 23 sin fallos, errores ni omisiones. Pasaron **126 comprobaciones puras del broker**, incluida una prueba que rechaza añadir el método de TTL al selector. Los 13 scripts PowerShell parsearon y `git diff --check` quedó conforme. SHA-256 de `backend/target/e-expired-session-fixture-pure.log` `5081e928730f52e7b803488e8986d4773e0e510d8eb0ff76a364dc3f5d87b7a2`. Queda pendiente la validación dinámica del fixture corregido.

### Evidencia conservada e inventario exacto

Los hashes del XML truncado y su resumen Surefire, la evidencia individual `ae94d00fc31d40d578168565c5d3d109a377355ab375877feaa1f51102720d79` y los entregables de conciliación de §49 y §51 coincidieron antes de generar el sobre. Se mantienen las **37 pruebas completas** de §49, entre ellas el contrato físico y E04. Los cuatro métodos con nodo XML individual completo y exitoso de §51 quedan excluidos del nuevo selector.

- `tokenIsHmacProtectedAndTtlsAndRenewalRespectAbsoluteLimit` acredita `PT30M`, `PT8H`, HMAC y la renovación con límite absoluto.
- `rotationClosesOnlyPresentedBrowserSessionAndInvalidCookieDoesNotBlock`.
- `consentIsHashBasedIdempotentAndRejectionKeepsSessionActive`.
- `createRejectsMissingInactiveUnsupportedAndInvalidDocument`.

El resumen Surefire de la clase interrumpida no acredita individualmente los casos cuyo nodo quedó incompleto o ausente. El nuevo lote incluye **ocho métodos de sesión** sobre un solo destino nuevo `standard_session_expired`.

- `textAnalysisReturns503AndPersistsNothingWhenAiIsDisabled`
- `activeAdminCannotCreateStandardSession`
- `realCookieHeaderCsrfProtectsCreateConsentAndClose`
- `onlyActiveStandardCanCreateSession`
- `historicalAdminSessionCannotBeUsedForSessionConsentOrAnalysis`
- `missingInvalidExpiredAndInactiveSessionsReturn401AndAreInvalidated`
- `corsAllowsExplicitDevOriginCredentialsAndCsrfHeaderOnly`
- `deletingUserWithSessionHistoryDeactivatesAndPreservesTraceability`

El destino `user_listing` corresponde a los **20 casos** de la clase completa `UserListingIntegrationTest`, que nunca inició en el lote anterior. Su inventario consta de ocho pruebas no parametrizadas y doce invocaciones parametrizadas de búsqueda y filtros. Los dos destinos del sobre son nuevos y tienen custodia nueva. La cobertura prevista suma **28 casos**, cero V17 y un máximo de seis recibos.

### Matriz consolidada

| Criterio | Estado |
|---|---|
| E01 / E-V03 | Acreditado. V1–V18 y contrato físico de §49, más contexto e Hibernate de §43. |
| E02 / E-V04 | Acreditado en §43. Diez V17 y rollback tardío. |
| E03 / E-V05 | Acreditado. Bootstrap, contenido, negativos y no-op de §49. |
| E04 / E-V06 | Acreditado en §49. ACL, D.4 y comprobación de ausencia de concesión a PUBLIC antes del rollback. |
| E05 / E-V07 | Acreditado. RuntimeGate de §49 y main de §43. |
| E06 / E-V08 | Parcial. Auditoría, ambos TTL y cuatro casos individuales de §51 acreditados. Pendientes los ocho métodos de sesión y veinte casos de usuarios del sobre. |
| E07 / E-V09 | Acreditado. Cuatro modalidades, TEXT corregido y reporting. |
| E08 / E-V10 | Acreditado. Admisión, idempotencia, concurrencia, leases, guías, vistas, términos y avisos. |
| E09 / E-V11 | Acreditado en catálogo, consultas, retención, tipos, dataset y reporting. Pendientes los cinco históricos de abajo. |

### Dos actividades finales después de E06

1. **Cinco escenarios históricos E09**, con alcance y autorización independientes. `UserPhoneMigrationTest` en V12→V13, `AnalysisImageMigrationTest` en V15→V16, `AnalysisAdmissionMigrationTest` en V9→V10, `ReportingMigrationTest` en V4→V17 y `GuidanceSeedMigrationTest` en V17. Cada caso usa su propio destino sintético histórico y no migra a V18.
2. **Regresión final E-V12**, con autorización independiente y línea base estable. Abarca la regresión pura acumulativa de §4.1 de la especificación y la validación integral de las 21 clases E01–E09 con 152 destinos V18 y 10 V17, hasta 466 recibos previstos. Debe conciliar los métodos y parámetros con XML frescos, recibos, hashes, integridad Git y limpieza, sin fallos, errores ni omisiones sin justificar. Los cinco históricos se referencian con sus evidencias separadas. El lote actual de E06 no inicia ninguna de estas actividades.

### Sobre único E_GROUPED pendiente de aprobación

ID `E01E-d440b9d0a76441b58af9`, SHA-256 `3ed766cee4f9a2bd59555b3353f27ffce472bb91498f805458570c553f7abb0f`, run `e01e_24c7fb6a308042f1`. Válido desde 19/12/2026 21:34:38 hasta 20/12/2026 05:34:38, hora de Lima. Dos V18 nuevos en PostgreSQL 16 local, `127.0.0.1:55433`. Se comprobó el contexto `desktop-linux`, la imagen aprobada, la ausencia de publicaciones y el enlace exclusivo del puerto en el host.

- Scope `C:\Users\HP\AppData\Local\Temp\identipat-e01e_24c7fb6a308042f1\scope.draft.json`. Raíces externas nuevas `approvals`, `digests`, `secrets`, `receipts` y `evidence`, sin archivos de emisión.
- Fixture externo `C:\Users\HP\AppData\Local\Temp\identipat-grouped-fixture-7fef436093d845dab640bcf0650c1f1e.json`, SHA-256 `f79bf81a92c315b3844eee6d057086dedf693dd46a1f942aaaaae81e9b184dab`.
- Imagen `sha256:f1c3376c26f2609ab9f29f71f824103fe2fcd8ee0346485cb6122a4f93df6f94`. Huella de fuentes `7022fa75a57483470fa7f6ecf793cef769efb4d8b9270fe9c4ad3e9129afea09`. SHA-256 del test de sesión `1f9b824d94e895772510a1aad8d2a7c4996c3c4875f8a4fd9f55426f854fa433`. El sobre vincula herramientas, selector y límites. Conserva la política de continuidad segura y parada global.

**F2-BD-01E sigue parcial.** Este borrador requiere aprobación expresa de su ID y SHA-256. No se iniciaron contenedores, históricos ni regresión integral.

## 53. E06 acreditado y alcance independiente de históricos E09

### Resultado del lote aprobado

El sobre `E01E-d440b9d0a76441b58af9`, SHA-256 `3ed766cee4f9a2bd59555b3353f27ffce472bb91498f805458570c553f7abb0f`, se ejecutó el 19/12/2026 21:38:38 y terminó el 19/12/2026 21:41:16, hora de Lima. El preflight verificó vigencia, selector de ocho métodos de sesión y clase de usuarios, hashes de fuentes, herramientas, migraciones, fixture y firma TSV, custodia nueva, imagen aprobada de PostgreSQL 16, Docker Desktop local y disponibilidad exclusiva de `127.0.0.1:55433`. También se cotejaron los hashes de las evidencias previas de §49 y §51. El supervisor terminó con código 0.

| Destino | Resultado Surefire | SHA-256 del XML fresco |
|---|---|---|
| `standard_session_expired` | 8 de 8 exitosos. Pasó `missingInvalidExpiredAndInactiveSessionsReturn401AndAreInvalidated`, incluida la cronología persistida antes del 401 y la invalidación. | `4b406144ba375ce95800ed17b7eae112dc54a17d45744da7b69c5530c0b1f9db` |
| `user_listing` | 20 de 20 exitosos. Paginación, búsquedas, filtros, orden y CSV. | `e669606b9f432d479bbd6b790387b0fd9c66edcc7e4b41b16f6aacb015ecbae1` |

Los **28 casos** terminaron sin fallos, errores ni omitidos. La conciliación comprobó que el selector de sesiones ejecutó exactamente los ocho métodos pendientes, con ambos XML completos. El broker emitió **seis recibos** de los seis previstos: target, manifest y open en cada destino. Se cotejaron documentos, observaciones, digests, contenedor, operación y OID, sin reutilización de los destinos anteriores. Ambos destinos quedaron retirados. No quedaron publicaciones ni listener del lote. La verificación final confirmó las fuentes aprobadas, V1–V18 y la firma física. Se conservan por separado los **37 casos completos de §49** y los **cuatro nodos individuales acreditados de §51**, incluido el método que confirma los TTL de 30 minutos y 8 horas, HMAC y renovación limitada por el vencimiento absoluto.

| Evidencia de `e01e_24c7fb6a308042f1/evidence` | SHA-256 |
|---|---|
| `preflight.json` | `a45f2c16f304b6576386e73146bb70fa650d483239dcced930525a48cdbe9fe1` |
| `supervisor.private.log` | `77b64584ffbc7d6163a0fc04b905a48822c3047e1fd7a6ebc1e47c31a052f9d1` |
| `broker.private.log` | `baea2a7f2e2a3ef66577dfcaf77d204b9bef8dda4977c364bb6cbbd800808ce8` |
| `integral-reconciliation.json` | `fec79d79ced2ae86c564ce934779986a61501b518b73e15bbbd3974c23cad406` |

### Matriz consolidada E01–E09

| Criterio | Estado |
|---|---|
| E01 / E-V03 | Acreditado. V1–V18 y contrato físico de §49, más contexto e Hibernate de §43. |
| E02 / E-V04 | Acreditado. Diez casos V17 y rollback tardío en §43. |
| E03 / E-V05 | Acreditado. Bootstrap, contenido, negativos y no-op de §49. |
| E04 / E-V06 | Acreditado. Matriz ACL, guardas D.4 y comprobación de ausencia de concesión a PUBLIC antes del rollback en §49. |
| E05 / E-V07 | Acreditado. RuntimeGate de §49 y main positivo y negativo de §43. |
| E06 / E-V08 | **Acreditado.** Evidencia previa de auditoría y escritores, 12 métodos de sesiones cubiertos entre los cuatro resultados individuales de §51 y los ocho de este lote, y los 20 casos de usuarios de este lote. |
| E07 / E-V09 | Acreditado. Cuatro modalidades, TEXT corregido y reporting. |
| E08 / E-V10 | Acreditado. Admisión, concurrencia, idempotencia, leases, guías, vistas, términos y avisos. |
| E09 / E-V11 | Parcial. Acreditados catálogo, consultas, retención, tipos, dataset y reporting. Pendientes los cinco escenarios históricos. |

E-V01 y E-V02 de este lote quedaron conformes. **F2-BD-01E sigue parcial** por los cinco históricos de E-V11 y la regresión final E-V12 con alcance independiente, línea base estable y conciliación de toda la evidencia.

### Alcance histórico E09 para revisión y aprobación independiente

Cinco destinos sintéticos nuevos y seriales, un contenedor PostgreSQL 16 por método, en Docker Desktop local. Se conserva la imagen PG16 ya verificada en el lote, `sha256:f1c3376c26f2609ab9f29f71f824103fe2fcd8ee0346485cb6122a4f93df6f94`, como referencia del borrador. Cada caso queda limitado al target histórico de la tabla. El alcance incluye los cinco métodos, los fixtures sintéticos que contienen, los XML frescos, el registro del target Flyway observado y la verificación de retiro por contenedor. Excluye V18 y la regresión integral. No se reutiliza el sobre agrupado.

| Clase y método exacto | Target y comprobación |
|---|---|
| `UserPhoneMigrationTest#v13DropsOnlyPhoneAndPreservesExistingUserAndMobilePhone` | V12→V13. Retiro de la columna de teléfono y preservación del usuario y su móvil. |
| `AnalysisImageMigrationTest#upgradesPopulatedV15ToV16WithoutLosingHistoricalPdfOrConstraints` | V15→V16. Conservación de PDF histórico y restricciones. |
| `AnalysisAdmissionMigrationTest#v10BackfillsLegacyAnalysesWithCompleteAndConstrainedMappings` | V9→V10. Relleno y restricciones de admisión para análisis previos. |
| `ReportingMigrationTest#migrationsPreserveHistoricalContextAndAllowOnlyReportVersions10And11` | V4→V17. Contexto histórico y versiones válidas 10 y 11. |
| `GuidanceSeedMigrationTest#v17PublishesUpdatedPatentGuidesAsNewVersionsWithValidHashes` | Base nueva hasta V17. Versiones nuevas de guías y hashes válidos. |

Fuentes revisadas para vincular al sobre independiente:

- `UserPhoneMigrationTest.java` SHA-256 `09dc43b8a0ec441108633a3c4102475b3aba529ccd9ad48ca46933827d70458d`.
- `GuidanceSeedMigrationTest.java` SHA-256 `90bda366cd8e5d3d12b9e9b6b673c0d1790b089f460b43119832fff3dcdec84f`.
- `ReportingMigrationTest.java` SHA-256 `4f2fd3f9a52d191c51d7d8a6b7cf98dbd4346ae2e07e652d10a52df64a2ef9e9`.
- `AnalysisImageMigrationTest.java` SHA-256 `ed3b11bd79f4cfae0475c8b2800a4f2780c0fc82191576fa311f1dc28019ec38`.
- `AnalysisAdmissionMigrationTest.java` SHA-256 `03876b24006cc6590b9621a3c85356ee994ed8bd6944692f18c67ac51f5eb478`.

**Preflight histórico pendiente.** Las cinco clases usan directamente `PostgreSQLContainer` y su URL JDBC. La revisión estática no encontró un bind explícito de loopback ni la configuración de CA y `sslmode=verify-full` exigida por el preflight de E. La consulta de configuración del bridge local reportó `0.0.0.0` como dirección de publicación predeterminada. No se arrancó un histórico para verificar un bind real. Antes de emitir un sobre ejecutable se debe confirmar publicación exclusiva en loopback y TLS verificable, y fijar endpoint, fuentes, raíces y vigencia. La ejecución requiere después una aprobación propia. En esta intervención no se modificó la infraestructura ni se ejecutaron históricos o E-V12.

## 54. Sobre ejecutable para los cinco históricos de E09

Se preparó un único alcance `E_HISTORICAL` para ejecutar en serie los cinco métodos ya inventariados. Se reutilizan el supervisor, el broker, la custodia y la preparación pre-V18 del harness. El generador admite el propósito histórico con un inventario fijo separado y cuotas de cero en los tramos V18 y V17 de E02. Se emite un recibo individual de target por escenario, hasta cinco recibos. La autorización del sobre y los recibos individuales siguen siendo controles distintos.

El perfil histórico usa el contenedor existente que solicita publicación en `127.0.0.1` y un certificado efímero con SAN para `localhost` y `127.0.0.1`. El broker comprueba la imagen y la publicación efectiva antes de emitir cada target, exige una sola publicación y valida por separado el certificado que presenta el endpoint TCP. JDBC usa `sslmode=verify-full` con la raíz efímera de ese contenedor, tanto para mantenimiento como para Flyway y el fixture. La conexión de mantenimiento verifica su identidad antes de crear la base y obtiene el OID y propietario registrados. Cada conexión migradora coteja el OID, la base, la IP, el puerto, el rol directo y la versión principal. Tras cada etapa se verifica el historial exitoso hasta el target exacto. El supervisor exige el XML completo de cada método y concilia target, identidad, historial y retiro del contenedor.

Se conservan las aserciones de los cinco tests y sus datos sintéticos. La ruta histórica no ejecuta V18 ni exige su firma física, bootstrap o apertura para runtime. Las ejecuciones normales de Maven y CI conservan su ruta sintética previa fuera de E. Un proceso del supervisor E con otro propósito no puede usar esa ruta. Los cambios del harness se limitan a la preparación pre-V18 y al adaptador de históricos. Las migraciones V1–V18, la configuración productiva de Flyway, la matriz ACL y las guardas de D.4 conservan su integridad.

| Destino | Target | Caso |
|---|---|---|
| `historical_phone` | V12 → V13 | `UserPhoneMigrationTest#v13DropsOnlyPhoneAndPreservesExistingUserAndMobilePhone` |
| `historical_image` | V15 → V16 | `AnalysisImageMigrationTest#upgradesPopulatedV15ToV16WithoutLosingHistoricalPdfOrConstraints` |
| `historical_admission` | V9 → V10 | `AnalysisAdmissionMigrationTest#v10BackfillsLegacyAnalysesWithCompleteAndConstrainedMappings` |
| `historical_reporting` | V4 → V17 | `ReportingMigrationTest#migrationsPreserveHistoricalContextAndAllowOnlyReportVersions10And11` |
| `historical_guides` | Base nueva → V17 | `GuidanceSeedMigrationTest#v17PublishesUpdatedPatentGuidesAsNewVersionsWithValidHashes` |

Maven offline compiló 118 fuentes de prueba y pasó **25 pruebas puras** de targets históricos, identidad literal, readiness y parada. Pasaron **138 comprobaciones puras del broker**, incluidas separación de propósitos, rechazo de V18, fuentes y conciliación de target, versiones y contenedor. Los 13 scripts PowerShell parsearon y `git diff --check` quedó conforme. SHA-256 de `backend/target/e-historical-pure.log` `cf33ba32aba24372e513bc16979dc29476991936d787787d1faa8eed9fb48e00`.

**Sobre pendiente de aprobación expresa.** ID `E01E-bed036d9c68b4c9989b8`, SHA-256 `3ae3905f6ec94b250e074a20ed90e06680ad6c5f476c041e222565d280844e6a`, run `e01e_85b2b86b6f6e47a3`. Vigente desde 19/12/2026 21:52:02 hasta 20/12/2026 05:52:02, hora de Lima. PostgreSQL 16 sintético en Docker Desktop `desktop-linux`, imagen `sha256:f1c3376c26f2609ab9f29f71f824103fe2fcd8ee0346485cb6122a4f93df6f94`, `127.0.0.1:55433`. El preflight sin contenedor verificó contexto, endpoint local, imagen, ausencia de publicaciones y enlace exclusivo del puerto. La observación efectiva de la publicación y de TLS queda reservada para los propios destinos del sobre aprobado.

- Scope `C:\Users\HP\AppData\Local\Temp\identipat-e01e_85b2b86b6f6e47a3\scope.draft.json`. Raíces externas nuevas `approvals`, `digests`, `secrets`, `receipts` y `evidence`, sin documentos emitidos.
- Archivo sintético requerido por el broker compartido `C:\Users\HP\AppData\Local\Temp\identipat-historical-fixture-5ef8aabd5cb847bf9fa83d17259168c3.json`, SHA-256 `f79bf81a92c315b3844eee6d057086dedf693dd46a1f942aaaaae81e9b184dab`. Las filas históricas de prueba están en las cinco clases y quedan vinculadas por la huella de fuentes `85dba4b4069d7a8d0fb180a302e4ac98c0fa2e378142c3546ae0f334fd06e8e3`.
- Tras aprobación, usar el supervisor existente con los argumentos `ScopePath`, `ApprovedScopeSha256`, `ApprovalId` y `FixturePath` de este sobre. Toda discrepancia de alcance, TLS, identidad, historial, expiración o retiro detiene el lote.

F2-BD-01E sigue parcial por los históricos E09 y E-V12. Se cotejaron los hashes de las evidencias de E06 y del lote de contrato físico antes de preparar el sobre. E01–E08 y el tramo funcional de E09 conservan la evidencia acreditada. No se iniciaron históricos ni E-V12.

## 55. E09 acreditado y sobre de regresión final E-V12

### Resultado del alcance histórico autorizado

El sobre `E01E-bed036d9c68b4c9989b8`, SHA-256 `3ae3905f6ec94b250e074a20ed90e06680ad6c5f476c041e222565d280844e6a`, se ejecutó en serie del 19/12/2026 21:54:58 al 19/12/2026 21:56:47, hora de Lima. El preflight comprobó vigencia, inventario de cinco, hashes de fuentes y herramientas, fixture, firma física, custodia nueva, imagen PostgreSQL 16 y Docker Desktop local. El puerto `127.0.0.1:55433` quedó disponible en enlace exclusivo. El supervisor terminó con código 0.

| Escenario | Etapas Flyway observadas | Resultado | SHA-256 del XML fresco |
|---|---|---|---|
| Teléfono | V12 → V13 | 1/1. Conservación del usuario y del móvil. | `f2cd9385397a9686f4c3d01b3d6221ec879c816c82e2fa654a8c0524c18f2133` |
| Imagen | V15 → V16 | 1/1. Preservación de PDF histórico y restricciones. | `3450acbfe5c60768625623446f579ce4edb1ecf1617cd4ebda2e98f178625ae4` |
| Admisión | V9 → V10 | 1/1. Relleno de datos previos y restricciones. | `fa707f2551ed2e111245d8f3d7b7b20f44bc6ef35622b908c3aefee1227a3ea8` |
| Reporting | V4 → V17 | 1/1. Contexto histórico y versiones de reporte 10 y 11. | `f3ae259fcaccad8d43295f45509b254a4f376434d4fa4c51c270f8f7d54ef8c5` |
| Semillas de guías | Base nueva → V17 | 1/1. Versiones y hashes de guías. | `90cabd84cdcdff30ad3a890e511ccf63b83b9b1c63d9ff1df2438dd127c779da` |

Pasaron los cinco casos, sin fallos, errores ni omisiones. El broker comprobó un contenedor nuevo y único por caso, publicación solo en IPv4 loopback y validación independiente del certificado presentado por PostgreSQL antes de emitir cada target. Las conexiones de mantenimiento, de Flyway y del fixture usaron `sslmode=verify-full`. Se concilió cada historial Flyway acotado, el OID, identidad y operación con su recibo individual y sus archivos de aprobación. V18 no se aplicó en ninguno de los cinco destinos. Se verificó el retiro de los cinco contenedores y la ausencia de publicaciones o listener al cierre. Las fuentes, V1–V18, firma física y guardas D.4 conservaron su integridad.

| Evidencia privada de `e01e_85b2b86b6f6e47a3/evidence` | SHA-256 |
|---|---|
| `preflight.json` | `32628a0368bd0833f1b2b348b3ef2a93fb94d0ba9cca398b474c5b84e6de5367` |
| `supervisor.private.log` | `19d2f7d7054b08c10100e3b8fe38c354ab58ab5ad31873137cdbb11ec16d2d42` |
| `broker.private.log` | `947d9b669469d597e2ab245a0e63f519cb8a8e053128eaccb5fa30d503b91216` |
| `integral-reconciliation.json` | `c1ec4922632814649698dac9c0ef1450bc01d2fd1b0f6fe1b2b29f678deecef5` |

### Matriz consolidada E01–E09

| Criterio | Estado |
|---|---|
| E01 / E-V03 | Acreditado. V1–V18 y contrato físico de §49, más contexto e Hibernate de §43. |
| E02 / E-V04 | Acreditado en §43. Diez negativos V17 y rollback tardío. |
| E03 / E-V05 | Acreditado. Bootstrap, contenido, negativos y no-op de §49. |
| E04 / E-V06 | Acreditado. D.4, matriz ACL y ausencia de concesión a PUBLIC antes del rollback en §49. |
| E05 / E-V07 | Acreditado. RuntimeGate de §49 y main de §43. |
| E06 / E-V08 | Acreditado. Auditoría previa, 12 métodos de sesiones entre §51 y §53, TTL exactos y 20 casos de usuarios en §53. |
| E07 / E-V09 | Acreditado. Cuatro modalidades, TEXT corregido y reporting. |
| E08 / E-V10 | Acreditado. Admisión, concurrencia, idempotencia, leases, guías, vistas, términos y avisos. |
| E09 / E-V11 | **Acreditado.** Tramo funcional previo y cinco históricos concluidos en este lote. |

E-V01 y E-V02 quedaron conformes para el lote histórico. **F2-BD-01E sigue parcial únicamente por E-V12**, que debe acreditar regresión pura y dinámica integral y conciliación final sobre la línea base estable.

### E-V12 pendiente de aprobación expresa

El alcance final consta de **43 clases de regresión pura**, comprobaciones puras del broker y **21 clases de integración E01–E09**. El lote integral usa **152 destinos V18 y 10 V17** nuevos, con un máximo de **466 recibos**, PostgreSQL 16 sintético local en `127.0.0.1:55433`. Conserva los cinco históricos en su custodia como evidencia independiente. El manifiesto fija los selectores, la huella SHA-256 de fuentes `85dba4b4069d7a8d0fb180a302e4ac98c0fa2e378142c3546ae0f334fd06e8e3`, el hash de las pruebas del broker y la reconciliación histórica. La portada del sobre y el manifiesto comparten ID y vigencia. Ambos hashes deben cotejarse antes de la ejecución y forman parte de la aprobación.

- ID `E01E-b6ed2a1eb0a94e5cb104`, run `e01e_7eb7fb41cc044df2`. Vigencia desde 19/12/2026 21:57:20 hasta 20/12/2026 05:57:20, hora de Lima.
- Scope `C:\Users\HP\AppData\Local\Temp\identipat-e01e_7eb7fb41cc044df2\scope.draft.json`, SHA-256 `a82137d57e354e4033b9da6f3f3e992d2959289fcfd285adcfb65d90a10bb663`.
- Manifiesto E-V12 `C:\Users\HP\AppData\Local\Temp\identipat-e01e_7eb7fb41cc044df2\e-v12.draft.json`, SHA-256 `df065da4104b77574f1dca0a7662da792c7d8d31d9f052f024647258c5b3e4c8`.
- Fixture sintético externo `C:\Users\HP\AppData\Local\Temp\identipat-final-fixture-f74ca141f84a4719a3e3a0326f470e31.json`, SHA-256 `f79bf81a92c315b3844eee6d057086dedf693dd46a1f942aaaaae81e9b184dab`. Custodia nueva, con las cinco raíces de operación sin archivos de emisión.

Al aprobarlo, ejecutar las verificaciones puras vinculadas y el supervisor con el inventario integral. Conciliar la totalidad de los métodos y parámetros con XML frescos, recibos, integridad de fuentes y migraciones y limpieza, con parada segura ante discrepancias. La preparación del borrador de E-V12 no creó contenedores ni ejecutó pruebas de regresión.

## 56. Cierre formal de F2-BD-01E

**Completado y validado. VALIDACIÓN E CONFORME — SOLO SINTÉTICA. 12/12 criterios de aceptación.**

La regresión final E-V12 se ejecutó con el sobre `E01E-b6ed2a1eb0a94e5cb104`, SHA-256 `a82137d57e354e4033b9da6f3f3e992d2959289fcfd285adcfb65d90a10bb663`, y el manifiesto SHA-256 `df065da4104b77574f1dca0a7662da792c7d8d31d9f052f024647258c5b3e4c8`. El preflight verificó los bytes aprobados, la vigencia, la custodia, los selectores y la integridad de las evidencias históricas independientes. Confirmó el entorno PostgreSQL 16 local en Docker Desktop, la imagen aprobada, el endpoint `127.0.0.1:55433` y la disponibilidad del puerto. La ejecución dinámica comenzó el 19/12/2026 22:02:24 y terminó el 19/12/2026 23:26:44, hora de Lima. El supervisor devolvió código 0.

### Resultados y conciliación

| Verificación | Resultado |
|---|---|
| Maven offline, regresión pura | **232/232** pruebas en 43 clases, sin fallos, errores ni omisiones. |
| Validadores puros del broker | **138/138** decisiones, sin Docker ni PostgreSQL en esta comprobación. |
| Maven offline, integración | **213/213** casos en 21 clases, sin fallos, errores ni omisiones. |
| XML Surefire | **64** documentos íntegros, 43 puros y 21 dinámicos, cotejados por selector y SHA-256. Los dinámicos son posteriores al inicio de su fase. |
| Destinos y recibos | **162/162** destinos nuevos. 152 V18 y 10 V17. **466/466** recibos, con 162 target, 152 manifest y 152 open. |
| Históricos de E09 | **5/5** acreditados y conciliados en la corrida independiente de §55. |

Para cada destino se verificaron las observaciones, los documentos y sus digests, la fase autorizada, la identidad del contenedor y el identificador de operación. Para cada cadena V18 se cotejó además el OID común de manifest/open y la vinculación con el manifiesto aprobado. Los nombres de base son deterministas por escenario. La comprobación de no reutilización distinguió los destinos por contenedor y operación, junto con la identidad PostgreSQL dentro de cada contenedor. Los 162 arranques correspondieron a los 162 recibos target. No hubo rechazos, destinos pendientes ni señales de parada.

La sonda E04 confirmó `runtimeSelect=true grantOption=false publicSelect=false` antes del intento de concesión, antes del rollback y después del rollback. Los casos de E02 se validaron sobre sus diez destinos V17 con V18 intacta. E06 confirmó de nuevo los TTL persistidos de 30 minutos y 8 horas, la renovación limitada por la expiración absoluta y la invalidación de la sesión caducada.

| Clase de integración | Casos conformes | SHA-256 del XML |
|---|---:|---|
| `AnalysisAdmissionHttpIntegrationTest` | 4/4 | `73e66228bf2dc23e21314a2b2d706b3e96367c3144fe03e6acee31ea43fcc1e1` |
| `AnalysisAdmissionServiceIntegrationTest` | 12/12 | `dfbaee577faef91751dbaa240250f1f6eee4cc64a3f010b4c75332c46ed15600` |
| `AudioAnalysisIntegrationTest` | 27/27 | `9d73267255f8098fcd30181e9c6e6698a07dbe357cf33fb4446508e0ea89f54d` |
| `ImageAnalysisDisabledIntegrationTest` | 1/1 | `088abe123b1ab4a862c9f44b3c3cdb08b70ccb0515770c38c9b428603c542430` |
| `ImageAnalysisIntegrationTest` | 11/11 | `ab3ce9951bf86cd04a5752fbf667d3a5c157e175af8bbe269e13ce44ddf48224` |
| `PdfAnalysisIntegrationTest` | 15/15 | `38385cbd6c43a1fb38f1133b368c3fe87caade7b6560c28f0ca58c54ba8f1318` |
| `AnalysisIdempotencyServiceIntegrationTest` | 11/11 | `938dd1e571f90e9dc2186287e169f6cbb1445a76c68d5e6865af5d0f5d6a468b` |
| `TextAnalysisIntegrationTest` | 23/23 | `9b17e8a58b5e5e58ff2bc55503c7a357eda4df21df8706ff492b2d771b705f48` |
| `GuidanceIntegrationTest` | 7/7 | `e6e1f1ec6da54e846b51af24299a188a4516a7943de3e6484f34241140cc6e7b` |
| `GuidanceViewIntegrationTest` | 9/9 | `99c0178efccea31ce34bdddabe7e7331da45761a3f9dff1e3e8dee4a24e1e907` |
| `IdentipatIaApplicationTests` | 7/7 | `0d56fefa440488df88035fc5aea09cc0c581e9aaa95a4ae794dbac1b483e7094` |
| `PersistentConsentIntegrationTest` | 5/5 | `46cb613b99ae7fc17c76324a6cb747718b212e4c003621e6b8a14e4556b2d7c4` |
| `EMainGateIT` | 1/1 | `5086d9d923bdb698598e6b9f92c8d67b6103190b9550b1d7d8363b85ffa50c52` |
| `EMainGateNegativeIT` | 1/1 | `ea8bff95cb0d00db6121e01bfcf09d64d7bad724880f5d3390c06b83ec031355` |
| `EPreV18GuardIT` | 10/10 | `a7cf4187c1a4d45aeeee9d9d5e26ea759a88b780301e406522baaf2c5837a6f4` |
| `EProvisioningContractIT` | 15/15 | `1b28a88746398e6ed92e8a434bb314c632be68e0afbb110d3e80bea09a6cf3d2` |
| `OperationalAnalysisDatasetIntegrationTest` | 5/5 | `8123e93c07f4d6cfc0e8cbce1cdbcc2c005f5b050a382c5192d5b05b28119dc6` |
| `OperationalAnalysisQueryIntegrationTest` | 6/6 | `56b76fdc1d9171bcbbed7630e9fc95b39292b3c7bd95cc0f2b8eba306ce6218e` |
| `ReportingIntegrationTest` | 11/11 | `ca658c28e80d1ae14b5bbfa439a4aacaba6f94d4a5bb728b4f73eaeeb04de0e6` |
| `StandardSessionIntegrationTest` | 12/12 | `9881476b5e84efba1e29a30c1f2fe44f3a4788f4d9d5725646276d89bed3e501` |
| `UserListingIntegrationTest` | 20/20 | `f73b6d0c3b1a5498a4eb6d69a0143a7dda2d089376551373cb50698f1ca2a7fe` |

### Integridad y limpieza

El HEAD de `develop` siguió en `4cfd3cd902f31a3c4e3fe5af0f28719090dfdf6e`. Se cotejaron la huella de fuentes `85dba4b4069d7a8d0fb180a302e4ac98c0fa2e378142c3546ae0f334fd06e8e3`, las herramientas vinculadas a ambos documentos de autorización, V1–V18, Flyway, la firma TSV y los componentes D.4. `git diff --check` quedó conforme y el índice Git no tenía archivos preparados. Los 162 contenedores PostgreSQL del lote y el contenedor auxiliar de Testcontainers fueron retirados. No quedó publicación ni listener en el puerto 55433. Las evidencias y recibos permanecen en custodia externa. Esta ejecución solo añadió la documentación de cierre al árbol de trabajo.

| Evidencia en `e01e_7eb7fb41cc044df2/evidence` | SHA-256 |
|---|---|
| `preflight.json` | `30522062f6bca69accb5e435f8d86b9327764e63b662d72fd73ca00a2b46dcd0` |
| `supervisor.private.log` | `77b64584ffbc7d6163a0fc04b905a48822c3047e1fd7a6ebc1e47c31a052f9d1` |
| `broker.private.log` | `158d7f9626bba03260267a5d32ba2522cfe2ab161dae168f58aefd08c6c56514` |
| `integral-reconciliation.json` | `502ce82779ab48fba03a2909344e451c470d246709774e3064a530d25e26ebb9` |
| `e-v12-final-reconciliation.json` | `9d76aae1ebf130a15d2e31e8980d6e02d89570b3d26c398b574a87d9b71559c0` |

`integral-reconciliation.json` inventaría los 64 XML de ambas fases y la cadena individual de los 466 recibos. `e-v12-final-reconciliation.json` vincula ese inventario, separa los 43 informes puros de los 21 informes dinámicos por el selector aprobado y coteja sus totales con Maven. El hash de conciliación histórica independiente sigue siendo `c1ec4922632814649698dac9c0ef1450bc01d2fd1b0f6fe1b2b29f678deecef5`.

### Matriz definitiva de aceptación

| Criterio | Estado y evidencia |
|---|---|
| E-V01 | **Conforme.** Autorización, línea base, V1–V18, fuentes, imagen y endpoint verificados. |
| E-V02 | **Conforme.** Broker aislado, 138 decisiones puras y 466 recibos individuales conciliados. |
| E-V03 / E01 | **Conforme.** Firma física, historial Flyway, seis GUC y base vacía antes del bootstrap. |
| E-V04 / E02 | **Conforme.** Diez negativos V17, subcasos de identidad y rollback tardío con preservación de semillas e historial. |
| E-V05 / E03 | **Conforme.** Bootstrap institucional sintético, contenido, casos negativos y reejecución no-op. |
| E-V06 / E04 | **Conforme.** ACL efectiva, separación de roles, apertura autorizada y ausencia de concesión a PUBLIC antes del rollback. |
| E-V07 / E05 | **Conforme.** RuntimeGate, main positivo y negativo, e Hibernate en modo validate. |
| E-V08 / E06 | **Conforme.** Auditoría por escritor, sesiones, TTL, consentimiento y acceso de usuarios. |
| E-V09 / E07 | **Conforme.** TEXT, PDF, AUDIO e IMAGE, atomicidad y contratos HTTP. |
| E-V10 / E08 | **Conforme.** Concurrencia, admisión, leases, idempotencia, replay y purga. |
| E-V11 / E09 | **Conforme.** Consultas, reporting, retención, tipos y cinco escenarios históricos en su alcance separado. |
| E-V12 | **Conforme.** Regresión final pura y dinámica completa, XML íntegros, recibos conciliados y limpieza verificada. |

Se cierra F2-BD-01E como validación sintética íntegra. V18 sigue sin aplicación institucional. No se realizó commit, push ni avance a F.
