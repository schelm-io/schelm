# ScHelm Worker Deployment Model

## Provided by

Operations provides this project for one concrete Worker deployment. Its Model
scripts supply the Worker version/replica count and the deployment-specific
Environment input. The packageless `models/environments.acme-worker-environments.yaml` copies the shared test/prod
Operations Environments into fresh `OpsEnvironment` children. Test retains
the shared client defaults; production supplies user/group/resource names and
an existing password Secret reference through `kafkaDeployments`.

The project contains no Order input and does not duplicate shared Environment
values. Call `WorkerEnvironments.Create.ForBase(shared, scriptFile)` after the shared
`EnvironmentProvider` has completed; the script receives it as construction
context and starts no nested independent factory. Both scripts are plain files
under `models/`, with portable GDSL mappings for editor support. The build no
longer declares their generated Script classes or publishes root-to-Script
classpath descriptors.

## Rough Helm counterpart

The closest Helm counterpart is the release-specific values file for the
Worker chart. Organization and stage defaults remain in a shared values layer.

## Published boundary

The build remains an IDE/compilation fixture and consumes the Worker Schema as
an ordinary published artifact. The deployment harness loads the files directly
and does not consume the compiled Worker Model JAR.

## YAML inputs and completion

Both loose inputs are YAML. `WorkerEnvironments.Create.ForBase(shared, file)`
copies the selected shared base before applying each Environment's values;
Worker Application and Environment Models complete independently. The preparer borrows the exact selected Environment and its Facts.
The shared Operations Template remains Groovy.

Run `./gradlew prepareModelAuthoring` after publishing the Schema Packages.
`assemble` and `test` also extract schemas from the resolved normal Package JARs
into `build/generated/schelm-json-schema`. The YAML modelines point there using
relative paths; no user-specific Maven-cache location is embedded.
