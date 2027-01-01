FROM python:3.12-slim
WORKDIR /app
COPY server.py index.html style.css page.js ./
RUN useradd --system nelvis && install -d -o nelvis -g nelvis /data
USER nelvis
ENV SMS_HOST=0.0.0.0 PORT=8085 SMS_DB=/data/sms.sqlite
VOLUME /data
EXPOSE 8085
HEALTHCHECK --interval=30s --timeout=5s CMD ["python", "-c", "import urllib.request as u; u.urlopen('http://127.0.0.1:8085/health', timeout=4)"]
CMD ["python", "server.py"]
