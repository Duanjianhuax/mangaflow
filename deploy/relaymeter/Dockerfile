FROM alpine:3.20
RUN apk add --no-cache ca-certificates wget
WORKDIR /app
COPY relaymeter /usr/local/bin/relaymeter
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=3s --start-period=5s \
  CMD wget -qO- http://127.0.0.1:8080/healthz || exit 1
ENTRYPOINT ["/usr/local/bin/relaymeter"]
