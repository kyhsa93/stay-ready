import json
import os
from pathlib import Path

import boto3
from botocore.config import Config


def initialize():
    env = os.environ
    client = boto3.client(
        "secretsmanager",
        endpoint_url="http://localstack:4566",
        region_name=env["AWS_REGION"],
        aws_access_key_id="test",
        aws_secret_access_key="test",
        config=Config(connect_timeout=2, read_timeout=2, retries={"total_max_attempts": 3}),
    )
    name = env["STAYREADY_SECRET_ID"]
    tokens = {"both": env["STAYREADY_OPERATOR_TOKEN"]}
    if Path("/run/stayready/mode").read_text():
        tokens.update(json.loads(env["SIM_TOKENS"]))
    secret = json.dumps({
        "dbPassword": env["STAYREADY_DB_PASSWORD"],
        "tokens": tokens,
    })
    try:
        current = client.get_secret_value(SecretId=name)
    except client.exceptions.ResourceNotFoundException:
        client.create_secret(Name=name, SecretString=secret)
    else:
        if current.get("SecretString") != secret:
            client.put_secret_value(SecretId=name, SecretString=secret)


if __name__ == "__main__":
    try:
        initialize()
    except Exception:
        raise SystemExit("로컬 시크릿 초기화 실패") from None
