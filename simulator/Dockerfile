FROM python:3.12-slim
WORKDIR /app
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1
RUN python -m pip install --no-cache-dir "PyMySQL[rsa]==1.1.2"
COPY . /app/simulator/
USER 10001:10001
HEALTHCHECK --interval=5s --timeout=10s --retries=6 CMD ["python", "-m", "simulator.health"]
CMD ["python", "-m", "simulator"]
