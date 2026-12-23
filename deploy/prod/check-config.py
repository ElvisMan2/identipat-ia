"""Pure Compose contract check with synthetic values; never starts containers."""

import json
import os
import re
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent
DB = ROOT / "compose.db.yml"
APP = ROOT / "compose.app.yml"
VERTEX = ROOT / "compose.vertex.yml"
SHA = lambda char: char * 64
BASE = {key: value for key, value in os.environ.items() if key not in {
    "POSTGRES_IMAGE", "PG_DB_IPV4", "PG_CONTROL_PASSWORD_HOST_PATH",
    "PG_SERVER_KEY_HOST_PATH", "PG_SERVER_CERT_HOST_PATH", "PG_CLIENT_CA_HOST_PATH",
    "PG_HBA_HOST_PATH", "IDENTIPAT_IMAGE", "PREPROCESSING_IMAGE",
    "RUNTIME_SECRETS_DIR", "OPEN_AUTH_HOST_PATH", "IDENTIPAT_OPEN_AUTH_SHA256",
    "VERTEX_ADC_HOST_PATH", "IDENTIPAT_AI_ENABLED", "ANALYSIS_WORKER_ENABLED",
}}
DB_ENV = {
    "POSTGRES_IMAGE": f"docker.io/library/postgres@sha256:{SHA('a')}",
    "PG_DB_IPV4": "172.31.240.10",
    "PG_CONTROL_PASSWORD_HOST_PATH": "/synthetic/control",
    "PG_SERVER_KEY_HOST_PATH": "/synthetic/server.key",
    "PG_SERVER_CERT_HOST_PATH": "/synthetic/server.crt",
    "PG_CLIENT_CA_HOST_PATH": "/synthetic/root.crt",
    "PG_HBA_HOST_PATH": "/synthetic/pg_hba.conf",
}
APP_ENV = {
    "IDENTIPAT_IMAGE": f"ghcr.io/example/identipat@sha256:{SHA('b')}",
    "PREPROCESSING_IMAGE": f"ghcr.io/example/preprocessing@sha256:{SHA('c')}",
    "RUNTIME_SECRETS_DIR": "/synthetic/runtime",
    "PG_CLIENT_CA_HOST_PATH": "/synthetic/root.crt",
    "OPEN_AUTH_HOST_PATH": "/synthetic/open.json",
    "IDENTIPAT_OPEN_AUTH_SHA256": SHA("d"),
}


def compose(files, env, *, quiet=False):
    with tempfile.TemporaryDirectory(prefix="identipat-prod-config-") as temp:
        env_file = Path(temp) / "synthetic.env"
        env_file.write_text("".join(f"{key}={value}\n" for key, value in env.items()), encoding="utf-8")
        args = ["docker", "compose", "--env-file", str(env_file)]
        for file in files:
            args.extend(["-f", str(file)])
        args.extend(["config", "--quiet" if quiet else "--format"])
        if not quiet:
            args.append("json")
        return subprocess.run(args, cwd=ROOT, env=BASE, capture_output=True, text=True)


def resolved(files, env):
    result = compose(files, env, quiet=True)
    assert result.returncode == 0, result.stderr
    result = compose(files, env)
    assert result.returncode == 0, result.stderr
    return json.loads(result.stdout)


def targets(service):
    return {volume["target"]: volume for volume in service.get("volumes", [])}


def check():
    spring = (ROOT.parent.parent / "backend/src/main/resources/application.yml").read_text(encoding="utf-8")
    spring += (ROOT.parent.parent / "backend/src/main/resources/application-prod.yml").read_text(encoding="utf-8")
    db = resolved([DB], DB_ENV)
    app = resolved([APP], APP_ENV)
    vertex = resolved([APP, VERTEX], APP_ENV | {"VERTEX_ADC_HOST_PATH": "/synthetic/adc.json",
                                                   "IDENTIPAT_AI_ENABLED": "true",
                                                   "ANALYSIS_WORKER_ENABLED": "true"})
    for files, env, key in [([DB], DB_ENV, "POSTGRES_IMAGE"),
                             ([DB], DB_ENV, "PG_DB_IPV4"),
                             ([APP], APP_ENV, "IDENTIPAT_IMAGE"),
                             ([APP], APP_ENV, "PREPROCESSING_IMAGE"),
                             ([APP], APP_ENV, "IDENTIPAT_OPEN_AUTH_SHA256"),
                             ([APP, VERTEX], APP_ENV | {"VERTEX_ADC_HOST_PATH": "/synthetic/adc.json"},
                              "VERTEX_ADC_HOST_PATH")]:
        missing = dict(env)
        del missing[key]
        assert compose(files, missing, quiet=True).returncode != 0, key

    for config, services in [(db, ["db"]), (app, ["app", "preprocessing"])]:
        assert sorted(config["services"]) == services
        for service in config["services"].values():
            assert re.fullmatch(r"[^\s]+@sha256:[0-9a-f]{64}", service["image"])
            assert service["pull_policy"] == "never"
            assert not service.get("privileged") and not service.get("network_mode")
            assert all("/var/run/docker.sock" not in str(m) for m in service.get("volumes", []))
    assert db["services"]["db"].get("ports") is None
    assert app["services"]["preprocessing"].get("ports") is None
    ports = app["services"]["app"]["ports"]
    assert len(ports) == 1 and ports[0]["host_ip"] == "127.0.0.1"
    assert ports[0]["published"] == "8082" and ports[0]["target"] == 8082
    assert db["services"]["db"]["networks"]["db"]["ipv4_address"] == DB_ENV["PG_DB_IPV4"]
    assert db["networks"]["db"]["external"] and app["networks"]["db"]["external"]
    assert db["networks"]["db"]["name"] == app["networks"]["db"]["name"]
    assert set(app["services"]["app"]["networks"]) == {"db", "app"}
    assert set(app["services"]["preprocessing"]["networks"]) == {"app"}
    assert all(volume["external"] for volume in (db["volumes"] | app["volumes"]).values())
    ae = app["services"]["app"]["environment"]
    pe = app["services"]["preprocessing"]["environment"]
    spring_inputs = set(re.findall(r"\$\{([A-Z][A-Z0-9_]*)(?::[^}]*)?\}", spring))
    other_sources = {"DB_PASSWORD", "JWT_SECRET", "STANDARD_SESSION_PEPPER",
                     "ANALYSIS_IDEMPOTENCY_HMAC_SECRET", "DB_NAME", "OPENAI_API_KEY",
                     "OPENAI_MODEL", "OPENAI_TIMEOUT"}
    assert not spring_inputs - set(ae) - other_sources, sorted(spring_inputs - set(ae) - other_sources)
    assert ae["SPRING_PROFILES_ACTIVE"] == "prod"
    assert ae["SPRING_CONFIG_IMPORT"] == "configtree:/run/runtime/"
    assert ae["DB_USER"] == "identipat_prod_runtime"
    assert ae["IDENTIPAT_ENV"] == "F_INSTITUTIONAL"
    assert "sslmode=verify-full" in ae["DB_URL"] and "sslrootcert=" in ae["DB_URL"]
    assert ae["IDENTIPAT_AI_ENABLED"] == "false" and ae["ANALYSIS_WORKER_ENABLED"] == "false"
    assert ae["ANALYSIS_IMAGE_ENABLED"] == "true"
    assert ae["ANALYSIS_IDEMPOTENCY_REQUIRED"] == "false"
    assert not {"DB_PASSWORD", "JWT_SECRET", "STANDARD_SESSION_PEPPER",
                "ANALYSIS_IDEMPOTENCY_HMAC_SECRET", "IDENTIPAT_ADMIN_PASSWORD",
                "IDENTIPAT_CONTROL_PASSWORD", "IDENTIPAT_MIGRATOR_PASSWORD"} & ae.keys()
    assert not {"GOOGLE_APPLICATION_CREDENTIALS", "OPENAI_API_KEY"} & ae.keys()
    assert "GOOGLE_APPLICATION_CREDENTIALS" not in pe
    assert pe["PREPROCESSING_ENV"] == "prod"
    for java, python in [("PDF_MAX_FILE_SIZE_BYTES", "PDF_MAX_FILE_SIZE_BYTES"),
                         ("PDF_MAX_PAGES", "PDF_MAX_PAGES"),
                         ("AUDIO_MAX_FILE_SIZE_BYTES", "AUDIO_MAX_FILE_SIZE_BYTES"),
                         ("AUDIO_MAX_DURATION_SECONDS", "AUDIO_MAX_DURATION_SECONDS"),
                         ("IMAGE_MAX_FILE_SIZE_BYTES", "IMAGE_MAX_FILE_SIZE_BYTES"),
                         ("IMAGE_MAX_PIXELS", "IMAGE_MAX_PIXELS")]:
        assert ae[f"ANALYSIS_{java}"] == pe[f"PREPROCESSING_{python}"]
    assert pe["PREPROCESSING_IMAGE_MAX_OUTPUT_SIZE_BYTES"] == "5242880"
    assert int(app["services"]["app"]["mem_limit"]) == 2147483648
    assert int(app["services"]["preprocessing"]["mem_limit"]) == 2147483648
    assert int(db["services"]["db"]["mem_limit"]) == 2147483648
    assert float(app["services"]["app"]["cpus"]) == 1.5
    assert float(app["services"]["preprocessing"]["cpus"]) == 1.5
    assert float(db["services"]["db"]["cpus"]) == 1.0
    assert "IDENTIPAT_OPEN_AUTH_SHA256" not in db["services"]["db"]["environment"]
    assert "/run/setup/server.key" in targets(db["services"]["db"])
    assert "/run/setup/pg_hba.conf" in targets(db["services"]["db"])
    for service in [db["services"]["db"], app["services"]["app"]]:
        for mount in service["volumes"]:
            if mount["type"] == "bind":
                assert mount["read_only"] and mount["bind"]["create_host_path"] is False
    assert targets(app["services"]["app"])["/run/runtime"]["read_only"]
    assert targets(app["services"]["app"])["/run/approvals/open-authorization.json"]["read_only"]
    assert targets(app["services"]["app"])["/run/trust/root.crt"]["read_only"]
    assert "/run/vertex/adc.json" not in targets(app["services"]["app"])
    assert targets(vertex["services"]["app"])["/run/vertex/adc.json"]["read_only"]
    assert vertex["services"]["app"]["environment"]["GOOGLE_APPLICATION_CREDENTIALS"] == "/run/vertex/adc.json"
    assert vertex["services"]["preprocessing"] == app["services"]["preprocessing"]
    print("PASS: DB-only, APP initial/final, missing inputs, isolation, mounts, limits and digests")


if __name__ == "__main__":
    check()
