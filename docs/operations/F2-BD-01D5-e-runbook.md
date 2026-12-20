# F2-BD-01D.5: ejecución futura E

**Estado:** procedimiento preparado, no ejecutado. D.5 solo compiló las fuentes y ejecutó pruebas puras. La autorización de D.5 no autoriza iniciar PostgreSQL, Flyway, Docker, Testcontainers, backend ni estas integraciones. La decisión y los documentos concretos pertenecen a E.

## Custodia y suministro externo

Cada escenario usa PostgreSQL 16 Testcontainers con TLS propio y `sslmode=verify-full`. El puerto fijo `IDENTIPAT_E_PORT` debe estar libre y ser idéntico en host/contenedor; las pruebas van en serie. `IDENTIPAT_E_APPROVAL_DIR` y `IDENTIPAT_E_DIGEST_DIR` son raíces existentes, separadas y externas al repositorio. Preparar raíces **nuevas para cada corrida**: las observaciones se escriben con `CREATE_NEW`, y repetir una clase en la misma raíz debe fallar cerrado. El harness solo crea su contenedor y su base sintética `d5_*`; no recibe `DB_URL` ni credenciales productivas.

Por escenario V18 completo, el harness emite `01-target-observation.json`, `02-provisioned-observation.json` y `03-open-observation.json`. Un responsable externo entrega, en fases, `target.json`/`target.sha256`, `manifest.json`/`manifest.sha256` más `admin-password.txt`, y `open.json`/`open.sha256`. Los documentos y digests deben corresponder a las observaciones, OID, roles, destino y operación efectivos. El harness comprueba bytes exactos y rechaza divergencias. El secreto ADMIN queda fuera del repositorio. Los escenarios E02 escalonados hasta V17 usan solo target/digest, pues no hacen bootstrap ni apertura. Cada espera del harness vence a los cinco minutos; el responsable prepara/aprueba el siguiente documento al observar la fase anterior.

`scripts/e-approval-install.ps1` instala atómicamente **documentos y digests ya aprobados**; verifica ubicación externa, SHA suministrado y observación de fase. No crea ni firma aprobaciones. Para varios escenarios, `scripts/e-approval-batch.ps1` lee un CSV externo con cabecera `Scenario,Phase,ApprovedDocument,ApprovedDigest,ApprovedAdminSecret`, espera observaciones y archivos aprobados existentes, e invoca el instalador. La fila `manifest` exige el archivo secreto; otras filas dejan ese campo vacío. Ejemplo futuro desde la raíz del repositorio, con rutas externas reales suministradas en E:

```powershell
$env:IDENTIPAT_E_PORT = '<puerto-exclusivo-aprobado>'
$env:IDENTIPAT_E_APPROVAL_DIR = '<raiz-externa-aprobaciones-nueva>'
$env:IDENTIPAT_E_DIGEST_DIR = '<raiz-externa-digests-nueva>'
.\scripts\e-approval-batch.ps1 -ExternalQueueCsv '<csv-externo-aprobado>' -ApprovalRoot $env:IDENTIPAT_E_APPROVAL_DIR -DigestRoot $env:IDENTIPAT_E_DIGEST_DIR -WatchMinutes 60
```

El CSV puede actualizarse externamente conforme aparezcan las observaciones; volver a ejecutar el lote procesa las filas pendientes. La salida `2` significa que faltan observaciones o insumos, **no** que deban inventarse aprobaciones. Una instalación parcial o digest incorrecto detiene el lote y requiere revisión externa. El instalador individual sirve para una fase:

```powershell
.\scripts\e-approval-install.ps1 -Scenario provisioning_contract -Phase target -ApprovedDocument '<target-aprobado-externo>' -ApprovedDigest '<digest-aprobado-externo>' -ApprovalRoot $env:IDENTIPAT_E_APPROVAL_DIR -DigestRoot $env:IDENTIPAT_E_DIGEST_DIR
```

En la selección combinada de abajo, las 17 clases adaptadas abren 150 destinos V18 completos: las tres primeras clases comparten una base por clase y las otras 14 usan una por invocación de prueba, incluidos 18 casos adicionales de parámetros AUDIO/PDF. `EProvisioningContractIT` y `EMainGateIT` añaden dos destinos V18. Por tanto, una corrida completa requiere **152 tríos** (456 pares documento/digest y 152 secretos ADMIN). `EPreV18GuardIT` añade **10 targets V17** (10 pares), total **466 pares**. `EMainGateNegativeIT` y `EPhysicalSignatureTest` no crean destinos. Los grupos individuales se solapan: ejecutarlos todos por separado multiplica aprobaciones; preferir la selección combinada una sola vez. El número puede variar si cambian las invocaciones parametrizadas, fallan antes de su fase final o se repiten pruebas. No agrupar bases de pruebas que necesitan aislamiento para reducir aprobaciones.

## Viabilidad y alternativa de autorización por lote (propuesta, no implementada)

La corrida combinada actual exige 466 pares documento/digest y 152 archivos de secreto ADMIN; los 162 destinos se abren en serie y cada fase espera como máximo cinco minutos. El instalador/lote existentes solo transportan insumos ya aprobados y reducen trabajo de copia, no decisiones de autorización. Una aprobación humana individual en cada fase puede superar la ventana de espera y vuelve poco viable una pasada completa sin un operador y una plataforma externa dedicados.

**Propuesta para evaluación antes de E:** una autoridad externa podría aprobar una delegación de lote limitada a `E_ISOLATED`, commit y SHA de V18 fijados, imagen PostgreSQL 16 de prueba, certificado/endpoint local observados, roles sintéticos, rango de escenarios, máximo de 152 destinos V18 y 10 V17, fixture ficticio y vencimiento corto. Un broker externo, separado del harness, verificaría cada observación real de puerto, OID, operación y fase, emitiría los documentos/digests individuales exigidos por D.4 y distribuiría secretos ADMIN sintéticos desde custodia externa. Conservaría un recibo por escenario y detendría el lote ante cualquier discrepancia. Así se podría aprobar el alcance una vez y delegar la emisión mecánica sin reutilizar una autorización entre bases.

Esta delegación cambiaría **quién puede emitir** aprobaciones por escenario. Requiere decisión explícita de política y diseño/revisión de la autoridad competente; **no está implementada ni autorizada por D.5**. Hasta entonces, D.4 y el harness siguen exigiendo exactamente los tres pares por destino V18 y un par por V17, con operación/OID/manifest/open independientes. No se acepta un digest de lote como sustituto, no se aprueba un destino F y no se generan aprobaciones dentro del test.

## Preflight y selectores

Antes de E, revisar con el responsable externo las raíces/CSV, el puerto TCP, la imagen PostgreSQL 16 aislada, certificados temporales, los roles sintéticos, la identidad/OID y la observación inicial; confirmar que el destino no existe y que no se dirige a infraestructura institucional. Ejecutar con autorización E explícita. Todos los comandos siguientes son **futuros y no ejecutados en D.5**. Desde `backend`, con las variables anteriores en el entorno, cada grupo usa un selector explícito y paralelismo JUnit deshabilitado. Para repetir cualquier grupo usar raíces externas nuevas.

| Grupo | Selector exacto `-Dtest` | Foco |
|---|---|---|
| E01 | `EProvisioningContractIT,IdentipatIaApplicationTests` | Cadena, catálogo, columnas, historia, GUC y Hibernate. |
| E02 | `EPreV18GuardIT` | V17 negativo, estado intacto y rollback Flyway tardío. |
| E03 | `EProvisioningContractIT` | Bootstrap/no-op/negativos. |
| E04 | `EProvisioningContractIT` | ACL, rol, apertura y DML negativo. |
| E05 | `EMainGateIT,EMainGateNegativeIT,EProvisioningContractIT` | Main real positivo/negativo y gate efectivo. |
| E06 | `EProvisioningContractIT,IdentipatIaApplicationTests,StandardSessionIntegrationTest,UserListingIntegrationTest,PersistentConsentIntegrationTest,GuidanceIntegrationTest,GuidanceViewIntegrationTest,ReportingIntegrationTest,OperationalAnalysisQueryIntegrationTest,OperationalAnalysisDatasetIntegrationTest,TextAnalysisIntegrationTest,PdfAnalysisIntegrationTest,AudioAnalysisIntegrationTest,ImageAnalysisIntegrationTest,ImageAnalysisDisabledIntegrationTest,AnalysisAdmissionHttpIntegrationTest,AnalysisAdmissionServiceIntegrationTest,AnalysisIdempotencyServiceIntegrationTest` | Auditoría, sesiones, consentimiento y acceso. |
| E07 | `TextAnalysisIntegrationTest,PdfAnalysisIntegrationTest,AudioAnalysisIntegrationTest,ImageAnalysisIntegrationTest,ImageAnalysisDisabledIntegrationTest,GuidanceIntegrationTest,ReportingIntegrationTest` | Cuatro modalidades, guías, reportes, HTTP y persistencia AUDIO. |
| E08 | `TextAnalysisIntegrationTest,AnalysisAdmissionHttpIntegrationTest,AnalysisAdmissionServiceIntegrationTest,AnalysisIdempotencyServiceIntegrationTest,GuidanceIntegrationTest,GuidanceViewIntegrationTest,ReportingIntegrationTest,PersistentConsentIntegrationTest` | Workers, leases, admisión, idempotencia y carreras. |
| E09 | `OperationalAnalysisQueryIntegrationTest,OperationalAnalysisDatasetIntegrationTest,PdfAnalysisIntegrationTest,ImageAnalysisIntegrationTest,PersistentConsentIntegrationTest,TextAnalysisIntegrationTest,ReportingIntegrationTest,EProvisioningContractIT` | Consultas, tipos, FK, retención e historia. |

PowerShell, desde `backend`:

```powershell
.\mvnw.cmd "-Dtest=EProvisioningContractIT,IdentipatIaApplicationTests" "-Djunit.jupiter.execution.parallel.enabled=false" test
.\mvnw.cmd "-Dtest=EPreV18GuardIT" "-Djunit.jupiter.execution.parallel.enabled=false" test
.\mvnw.cmd "-Dtest=EProvisioningContractIT" "-Djunit.jupiter.execution.parallel.enabled=false" test
.\mvnw.cmd "-Dtest=EProvisioningContractIT" "-Djunit.jupiter.execution.parallel.enabled=false" test
.\mvnw.cmd "-Dtest=EMainGateIT,EMainGateNegativeIT,EProvisioningContractIT" "-Djunit.jupiter.execution.parallel.enabled=false" test
.\mvnw.cmd "-Dtest=EProvisioningContractIT,IdentipatIaApplicationTests,StandardSessionIntegrationTest,UserListingIntegrationTest,PersistentConsentIntegrationTest,GuidanceIntegrationTest,GuidanceViewIntegrationTest,ReportingIntegrationTest,OperationalAnalysisQueryIntegrationTest,OperationalAnalysisDatasetIntegrationTest,TextAnalysisIntegrationTest,PdfAnalysisIntegrationTest,AudioAnalysisIntegrationTest,ImageAnalysisIntegrationTest,ImageAnalysisDisabledIntegrationTest,AnalysisAdmissionHttpIntegrationTest,AnalysisAdmissionServiceIntegrationTest,AnalysisIdempotencyServiceIntegrationTest" "-Djunit.jupiter.execution.parallel.enabled=false" test
.\mvnw.cmd "-Dtest=TextAnalysisIntegrationTest,PdfAnalysisIntegrationTest,AudioAnalysisIntegrationTest,ImageAnalysisIntegrationTest,ImageAnalysisDisabledIntegrationTest,GuidanceIntegrationTest,ReportingIntegrationTest" "-Djunit.jupiter.execution.parallel.enabled=false" test
.\mvnw.cmd "-Dtest=TextAnalysisIntegrationTest,AnalysisAdmissionHttpIntegrationTest,AnalysisAdmissionServiceIntegrationTest,AnalysisIdempotencyServiceIntegrationTest,GuidanceIntegrationTest,GuidanceViewIntegrationTest,ReportingIntegrationTest,PersistentConsentIntegrationTest" "-Djunit.jupiter.execution.parallel.enabled=false" test
.\mvnw.cmd "-Dtest=OperationalAnalysisQueryIntegrationTest,OperationalAnalysisDatasetIntegrationTest,PdfAnalysisIntegrationTest,ImageAnalysisIntegrationTest,PersistentConsentIntegrationTest,TextAnalysisIntegrationTest,ReportingIntegrationTest,EProvisioningContractIT" "-Djunit.jupiter.execution.parallel.enabled=false" test
```

Unix, desde `backend`:

```sh
./mvnw '-Dtest=EProvisioningContractIT,IdentipatIaApplicationTests' '-Djunit.jupiter.execution.parallel.enabled=false' test
./mvnw '-Dtest=EPreV18GuardIT' '-Djunit.jupiter.execution.parallel.enabled=false' test
./mvnw '-Dtest=EProvisioningContractIT' '-Djunit.jupiter.execution.parallel.enabled=false' test
./mvnw '-Dtest=EProvisioningContractIT' '-Djunit.jupiter.execution.parallel.enabled=false' test
./mvnw '-Dtest=EMainGateIT,EMainGateNegativeIT,EProvisioningContractIT' '-Djunit.jupiter.execution.parallel.enabled=false' test
./mvnw '-Dtest=EProvisioningContractIT,IdentipatIaApplicationTests,StandardSessionIntegrationTest,UserListingIntegrationTest,PersistentConsentIntegrationTest,GuidanceIntegrationTest,GuidanceViewIntegrationTest,ReportingIntegrationTest,OperationalAnalysisQueryIntegrationTest,OperationalAnalysisDatasetIntegrationTest,TextAnalysisIntegrationTest,PdfAnalysisIntegrationTest,AudioAnalysisIntegrationTest,ImageAnalysisIntegrationTest,ImageAnalysisDisabledIntegrationTest,AnalysisAdmissionHttpIntegrationTest,AnalysisAdmissionServiceIntegrationTest,AnalysisIdempotencyServiceIntegrationTest' '-Djunit.jupiter.execution.parallel.enabled=false' test
./mvnw '-Dtest=TextAnalysisIntegrationTest,PdfAnalysisIntegrationTest,AudioAnalysisIntegrationTest,ImageAnalysisIntegrationTest,ImageAnalysisDisabledIntegrationTest,GuidanceIntegrationTest,ReportingIntegrationTest' '-Djunit.jupiter.execution.parallel.enabled=false' test
./mvnw '-Dtest=TextAnalysisIntegrationTest,AnalysisAdmissionHttpIntegrationTest,AnalysisAdmissionServiceIntegrationTest,AnalysisIdempotencyServiceIntegrationTest,GuidanceIntegrationTest,GuidanceViewIntegrationTest,ReportingIntegrationTest,PersistentConsentIntegrationTest' '-Djunit.jupiter.execution.parallel.enabled=false' test
./mvnw '-Dtest=OperationalAnalysisQueryIntegrationTest,OperationalAnalysisDatasetIntegrationTest,PdfAnalysisIntegrationTest,ImageAnalysisIntegrationTest,PersistentConsentIntegrationTest,TextAnalysisIntegrationTest,ReportingIntegrationTest,EProvisioningContractIT' '-Djunit.jupiter.execution.parallel.enabled=false' test
```

Cada línea corresponde, en orden, a E01–E09 y es una **corrida alternativa**, no una secuencia sobre las mismas raíces. Selección combinada, para una sola pasada E con raíces nuevas:

```powershell
.\mvnw.cmd "-Dtest=EProvisioningContractIT,EPreV18GuardIT,EMainGateIT,EMainGateNegativeIT,IdentipatIaApplicationTests,StandardSessionIntegrationTest,UserListingIntegrationTest,PersistentConsentIntegrationTest,GuidanceIntegrationTest,GuidanceViewIntegrationTest,ReportingIntegrationTest,OperationalAnalysisQueryIntegrationTest,OperationalAnalysisDatasetIntegrationTest,TextAnalysisIntegrationTest,PdfAnalysisIntegrationTest,AudioAnalysisIntegrationTest,ImageAnalysisIntegrationTest,ImageAnalysisDisabledIntegrationTest,AnalysisAdmissionHttpIntegrationTest,AnalysisAdmissionServiceIntegrationTest,AnalysisIdempotencyServiceIntegrationTest" "-Djunit.jupiter.execution.parallel.enabled=false" test
```

```sh
./mvnw '-Dtest=EProvisioningContractIT,EPreV18GuardIT,EMainGateIT,EMainGateNegativeIT,IdentipatIaApplicationTests,StandardSessionIntegrationTest,UserListingIntegrationTest,PersistentConsentIntegrationTest,GuidanceIntegrationTest,GuidanceViewIntegrationTest,ReportingIntegrationTest,OperationalAnalysisQueryIntegrationTest,OperationalAnalysisDatasetIntegrationTest,TextAnalysisIntegrationTest,PdfAnalysisIntegrationTest,AudioAnalysisIntegrationTest,ImageAnalysisIntegrationTest,ImageAnalysisDisabledIntegrationTest,AnalysisAdmissionHttpIntegrationTest,AnalysisAdmissionServiceIntegrationTest,AnalysisIdempotencyServiceIntegrationTest' '-Djunit.jupiter.execution.parallel.enabled=false' test
```

Las cinco migraciones históricas se corren aparte, con sus targets V13/V16/V10/V17/V17, sin V18:

```powershell
.\mvnw.cmd "-Dtest=UserPhoneMigrationTest,AnalysisImageMigrationTest,AnalysisAdmissionMigrationTest,ReportingMigrationTest,GuidanceSeedMigrationTest" "-Djunit.jupiter.execution.parallel.enabled=false" test
```

```sh
./mvnw '-Dtest=UserPhoneMigrationTest,AnalysisImageMigrationTest,AnalysisAdmissionMigrationTest,ReportingMigrationTest,GuidanceSeedMigrationTest' '-Djunit.jupiter.execution.parallel.enabled=false' test
```

La regresión pura D.5 son las 37 clases de la especificación §8 y `EPhysicalSignatureTest`; se ejecutó localmente en D.5 y posteriormente con Maven Wrapper offline: 196/196 pruebas, sin fallos, errores ni omitidas. Véase §8.4 del informe D.5 aprobado. El workflow CI existente conserva backend Maven/Testcontainers/Flyway y preprocessing Python 3.12/pytest/Ruff/Docker; no se ejecutó ni cambió en D.5.

## Validación manual D.5 con Maven Wrapper (solo pruebas puras)

Estos comandos se ejecutaron manualmente desde `backend` después del corte inicial D.5: `test-compile` compiló 108 fuentes de prueba y Surefire ejecutó 196/196 pruebas puras, sin fallos, errores ni omitidas, según §8.4 del informe D.5 aprobado. La restricción inicial de acceso a la caché del Wrapper es un antecedente superado. El selector contiene las 37 clases puras de la especificación §8 y las cuatro pruebas puras de `EPhysicalSignatureTest`. En E, repetir la regresión previa y posterior si cambian tests, fixtures o broker. El selector vigente incluye además el arranque acotado de auditoría, la parada del aprovisionamiento integral y la espera JDBC inicial.

```powershell
.\mvnw.cmd -o -DskipTests test-compile
.\mvnw.cmd -o "-Dtest=AuditInfrastructureTest,HttpAuditContextFactoryTest,JpaAuditFieldsMappingTest,ProductionConfigurationTest,UserServiceTest,UserAuditContextResolverTest,UserSecurityWebMvcTest,StandardSessionResolverAuditTest,StandardSessionServiceAuditTest,StandardSessionControllerAuditTest,LegalDocumentServiceTest,TermsAcceptanceServiceTest,ProtectionGuideAuditTest,GuidanceViewAuditTest,ReportDisclaimerAuditTest,AnalysisAccessAuditTest,AnalysisCreationAuditTest,AnalysisClaimAuditTest,AnalysisAttemptAuditTest,AnalysisAdmissionAuditTest,AnalysisIdempotencyAuditTest,AnalysisRetentionSqlTest,AnalysisIdempotencyServiceTest,AnalysisWorkerRejectionTest,AnalysisAttemptServicePromptVersionTest,AnalysisReportContextServiceTest,AnalysisApplicationServiceAdmissionTest,AnalysisControllerAdmissionWebMvcTest,ProvisioningTargetTest,ProvisioningRunnerTest,BoundFlywayDataSourceTest,PrivilegePlanTest,RuntimeGateTest,MigrationIntegrityTest,BootstrapManifestTest,BootstrapRunnerTest,SchemaContractTest,EPhysicalSignatureTest,UserAuditConfigurationTest,EIntegralStopListenerTest,EPostgresReadinessTest" test
```

## Evidencia y parada

En E registrar las observaciones y aprobaciones fuera del repositorio, resultado de las pruebas, cadena/checksums, identidad/OID, catálogo, seis GUC efectivos, rollback, ACL/CONNECT, gate, Hibernate y carreras. No registrar secretos, inputs, prompts, respuestas ni resultados completos. Si falla cualquier fase, conservar evidencia técnica, detener la corrida y descartar solo el contenedor propio. No ejecutar `clean`, `repair`, `DROP`, `TRUNCATE`, `setval` ni reintentar sobre el destino fallido. La siguiente prueba requiere una operación y destino aislados nuevos. La validación de contenido institucional real, topología, roles, credenciales y DNI/CE pertenece a F; D.5 y E usan solo fixture ficticio aprobado externamente.
