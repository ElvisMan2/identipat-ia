# F2-BD-01D.4: aprovisionamiento de una base nueva

Este runbook describe una operación futura. D.4 solo entrega el mecanismo; no autoriza ejecutarlo. La fase E requiere una base PostgreSQL 16 aislada y fixtures aprobadas. La fase F requiere aprobación institucional, contenido final, roles y topología reales. La aplicación normal sigue usando `IdentipatIaApplication`; el CLI es `com.mnk.identipatia.provisioning.ProvisioningCli` y no arranca Spring.

## Autoridad y controles de plataforma

El responsable autoriza por separado **crear**, **sembrar** y **abrir**. La plataforma custodia los JSON de autorización, sus SHA-256 aprobados por un canal distinto, las credenciales y el directorio del recibo. Un hash calculado desde un archivo editable por el operador no acredita aprobación. El control DBA debe tener capacidad para crear una base con `template0`, designar owner y alternar `ALLOW_CONNECTIONS`; el runner exige rol de control superusuario y no lo crea ni lo eleva. El migrador es owner de la base y los objetos; el runtime es LOGIN distinto, sin membresías ni atributos privilegiados. El runtime nunca recibe la clave del migrador. La plataforma limita la red y el acceso a los roles de control/migrador antes de V1 y excluye otros DBA durante toda la operación. El advisory lock solo coordina participantes; no detiene conexiones de DBA u operadores ajenos. El runner verifica ACL y sesiones, no termina conexiones.

No usar un destino existente, aunque esté vacío. El runner crea una sola base nueva con conexiones inicialmente deshabilitadas, revoca `PUBLIC`, habilita conexión para el migrador y después verifica OID, nombre, IP/puerto TCP observados, rol directo, servidor primario 16, ausencia de historia y objetos. El reloj `clock_timestamp()` de esa base antes de V1 fija `provisioning_started_at`. Un error deja la base cerrada a runtime para inspección; nunca se usa `DROP`, `clean`, `repair`, `restore`, `baseline` ni un segundo `migrate` sobre ella.

## Entradas protegidas

El JSON `target` contiene exactamente los campos `environment` (`E_ISOLATED` o `F_INSTITUTIONAL`), `host`, `port`, `database`, `maintenanceDatabase`, `controlRole`, `migratorRole`, `runtimeRole`, `operationId` (UUID no cero), `approvalReference` y `expectedServerAddress` (representación exacta de `inet_server_addr()::text`). Los identificadores SQL aceptan solo letras ASCII, dígitos y `_`, máximo 63 bytes. La plataforma aprueba el digest de los bytes exactos con `IDENTIPAT_APPROVED_TARGET_SHA256`. Un nombre protegido o ya existente se rechaza.

El recibo JSON de `create` contiene `operationId`, entorno, base, OID, IP, puerto y hora DB previa. Se crea con `CREATE_NEW` en ruta protegida suministrada por la plataforma. No contiene contenido ni secretos; tampoco sustituye la revalidación de DB. Se conserva fuera del repositorio. La misma provisión y el mismo OID son obligatorios para `bootstrap`, `prepare-permissions` y `open`.

El JSON `manifest` contiene `operationId`, `environment`, `approvalReference`, `sourceReference`, `sourceVersion`, `fixture`, `guides`, `disclaimer`, `legal` y `admin`. El digest **aprobado externamente** de los bytes exactos se entrega como `IDENTIPAT_APPROVED_MANIFEST_SHA256`. `fixture=true` solo se permite en `E_ISOLATED`. Cada guía declara UUID `id` aprobado y no nulo, `type`, `version`, `status` (`ACTIVE`/`DRAFT`), `description`, HTML ya sanitizado, `sha256`, `lastVerifiedAt` y `activatedAt` cuando está activa. Se exige exactamente una guía activa por cada uno de los siete tipos; versiones adicionales autorizadas pueden ser borradores. Los contadores se calculan como máximo de cada tipo más uno. El aviso y documento legal también declaran UUID `id` aprobados. El aviso declara versión compatible con la próxima `nextval` real, título, contenido, hash y fecha de activación. El documento legal declara título, HTML sanitizado, hash, vigencia y captura histórica. El ADMIN declara nombres, documento/tipo, nacimiento, género, correo, celular y profesión reales autorizados. La contraseña inicial va únicamente en `IDENTIPAT_ADMIN_PASSWORD`, nunca en JSON, argumento ni recibo. El encoder es BCrypt, como `SecurityConfig`.

El JSON de apertura contiene `operationId`, `environment`, `database`, `oid`, `address`, `port`, `runtimeRole`, `bootstrapManifestSha256` y una `approvalReference` distinta de la de creación. Su digest aprobado por la plataforma se entrega como `IDENTIPAT_APPROVED_OPEN_SHA256`. El runtime recibe ese archivo por `IDENTIPAT_OPEN_AUTH_PATH`, el digest por `IDENTIPAT_OPEN_AUTH_SHA256`, el entorno por `IDENTIPAT_ENV` y sus credenciales a través de `spring.datasource.url/username/password` (habitualmente resueltas desde `DB_URL`, `DB_USER`, `DB_PASSWORD`). Las propiedades Spring de mayor prioridad prevalecen y son las que verifica el gate. Configuraciones Hikari alternativas de destino o identidad se rechazan. La autorización del runtime no contiene credenciales de control/migrador ni contenido. La plataforma impide edición no autorizada de archivo, digest y variables; no se presupone firma digital o infraestructura criptográfica no definida.

## Comandos futuros (no ejecutados en D.4)

Desde `backend`, con Java 21 y dependencias aprobadas ya disponibles, preparar el classpath separado sin arrancar el backend:

```powershell
.\mvnw.cmd -DskipTests package
.\mvnw.cmd dependency:copy-dependencies -DincludeScope=runtime -DoutputDirectory=target/provisioning-lib
$ProvisioningClasspath = 'target/classes;target/provisioning-lib/*'
java -cp $ProvisioningClasspath com.mnk.identipatia.provisioning.ProvisioningCli create <target.json> <receipt-output.json>
java -cp $ProvisioningClasspath com.mnk.identipatia.provisioning.ProvisioningCli bootstrap <target.json> <receipt.json> <manifest.json>
java -cp $ProvisioningClasspath com.mnk.identipatia.provisioning.ProvisioningCli prepare-permissions <target.json> <receipt.json>
java -cp $ProvisioningClasspath com.mnk.identipatia.provisioning.ProvisioningCli open <target.json> <receipt.json> <open-authorization.json> <manifest.json>
```

Las variables `IDENTIPAT_CONTROL_PASSWORD`, `IDENTIPAT_MIGRATOR_PASSWORD` y los digests aprobados se inyectan desde el almacén de secretos de plataforma; `bootstrap`/`open` además reciben `IDENTIPAT_ADMIN_PASSWORD`. No imprimirlas, escribirlas en scripts versionados ni pasarlas por argumentos. Las rutas son archivos externos protegidos, no plantillas de producción del repositorio. No ejecutar ninguno de estos comandos en D.4.

## Orden y verificaciones

1. Confirmar autorización y aislamiento de red/DBA, credenciales separadas y destino primario TCP. `create` toma lock de mantenimiento, rechaza destino existente, crea con `template0`, revoca acceso público y comprueba exclusividad.
2. Flyway programático usa solo `classpath:db/migration` V1–V18, `public.flyway_schema_history`, `validateOnMigrate=true`, `baselineOnMigrate=false`, `cleanDisabled=true`, `outOfOrder=false`, target 18. Cada conexión física entregada por `BoundFlywayDataSource` verifica OID, usuario, IP y puerto, fija con `set_config(..., false)` parametrizado y relee las seis GUC: `provisioning_mode=NEW_ISOLATED_DB`, UUID, base, dirección, puerto e instante DB previo. El runtime no recibe estas GUC.
3. Comprobar 18 versiones exitosas y `validate`, 19 tablas/290 columnas/147 constraints/índices y dos secuencias del modelo, auditoría, `public` sin objetos funcionales legados y 19 tablas vacías. V18 retira 2 avisos, 9 guías y 7 contadores provisionales; no se copian sus textos. La verificación real de catálogo, checksums Flyway, locks, rollback, driver y GUC se reserva a E.
4. `bootstrap` valida todo el manifiesto antes de escribir, exige `CONNECT` runtime bloqueado y ninguna otra sesión, transacciona las seis tablas iniciales y comprueba el conjunto exacto. Repetir la misma operación contra el mismo OID solo produce no-op si todos los registros coinciden, incluida la contraseña mediante `PasswordEncoder.matches`; un estado parcial o distinto falla sin overwrite. No se usa como mantenimiento después de la apertura. No se cargan usuarios STANDARD, sesiones, consentimientos, aceptaciones ni análisis.
5. `prepare-permissions` revoca privilegios públicos, aplica la matriz por tabla, USAGE de esquema, SELECT de historia y USAGE de dos secuencias. Verifica que runtime no tiene CONNECT, TEMP, CREATE, propiedad ni membresía. No crea cuentas. La plataforma verifica también ACL heredadas, default privileges y alcance de red.
6. `open` exige autorización distinta y el mismo manifiesto aprobado, verifica de forma read-only el bootstrap exacto y el secreto del ADMIN, identidad, contenido vigente y privilegios; solo entonces concede CONNECT en transacción. La plataforma habilita el servicio/red tras comprobar el resultado. Un fallo de apertura revierte el grant de esa transacción.
7. `IdentipatIaApplication.main` registra `RuntimeGate` en `ApplicationPreparedEvent`: después de resolver ConfigData, perfiles, argumentos y propiedades Spring, pero antes de `refresh` del contexto y de arrancar HTTP, workers o schedulers. Con credencial runtime únicamente lee autorización, identidad, historia, catálogo, contenido vigente y permisos. Sin autorización o ante cualquier error, no inicia el backend. En reinicios se valida la situación vigente; no exige tablas vacías ni congela ediciones ADMIN legítimas.

## Matriz runtime

`S` = SELECT, `I` = INSERT, `U` = UPDATE, `D` = DELETE. Ningún grant de tabla o secuencia es `ALL`; la historia tiene solo SELECT para el gate.

| Tabla | Derechos runtime |
|---|---|
| TM_USUARIO | S I U D |
| TE_SESION_ESTANDAR | S I U |
| TH_EVENTO_CONSENTIMIENTO | S I |
| TT_ANALISIS | S I U |
| TT_ENTRADA_ANALISIS | S I |
| TE_INVOCACION_IA | S I U |
| TT_RESULTADO_ANALISIS | S I |
| TG_AVISO_REPORTE | S I U |
| TT_CONTEXTO_REPORTE | S I |
| TG_CONTADOR_VERSION_GUIA | S U |
| TC_GUIA_PROTECCION | S I U |
| TE_VISUALIZACION_GUIA | S I |
| TH_DOCUMENTO_LEGAL | S I |
| TG_DOCUMENTO_LEGAL | S I U |
| TH_ACEPTACION_TERMINOS | S I |
| TT_ADMISION_ANALISIS | S I U |
| TE_IDEMPOTENCIA_ANALISIS | S I U D |
| TT_DOCUMENTO_PDF_ANALISIS | S I D |
| TT_DOCUMENTO_IMAGEN_ANALISIS | S I D |

Las dos secuencias tienen USAGE para `nextval`, sin UPDATE/`setval` de runtime. `PUBLIC` no obtiene CONNECT/TEMP, CREATE de esquema ni DML. Bootstrap usa el migrador: BST:GUIDE_BOOTSTRAP en contador/guías, BST:REPORT_BOOTSTRAP en aviso, BST:LEGAL_BOOTSTRAP solo para INSERT inicial en legal/historia, BST:ADMIN_PROVISIONING en primer ADMIN. Ediciones posteriores siguen las rutas ADM existentes.

## Fallos y recuperación

Un fallo de creación, migración, postcondición, bootstrap, grants o apertura se conserva para análisis sin reintento destructivo. Si la base fue creada, no ejecutar `create` ni `migrate` de nuevo contra ella. El responsable decide un nuevo destino aislado y una nueva operación autorizada, o una recuperación investigada por la plataforma. Un bootstrap parcial por error transaccional no debe abrir; la secuencia puede haber avanzado aunque el DML haya revertido. No usar `setval` ni reset. `REVOKE CONNECT` no corta sesiones ya activas: bloquear servicio/red y verificar sesiones antes de cualquier recuperación. El modelo confía en DBA y red de plataforma; los mocks D.4 no prueban el aislamiento real.
