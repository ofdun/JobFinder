FROM python:3.13-alpine
WORKDIR /app
COPY server.py .
USER 65534:65534
EXPOSE 8090
CMD ["python", "server.py"]
