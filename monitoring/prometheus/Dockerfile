FROM prom/prometheus:latest

COPY monitoring/prometheus/prometheus-aws.yml /etc/prometheus/prometheus.yml

EXPOSE 9090

CMD [
    "--config.file=/etc/prometheus/prometheus.yml",
    "--storage.tsdb.path=/prometheus",
    "--storage.tsdb.retention.time=2d",
    "--web.enable-lifecycle"
]