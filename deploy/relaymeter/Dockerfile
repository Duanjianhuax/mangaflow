FROM alpine:3.20
RUN apk add --no-cache ca-certificates curl
WORKDIR /app
COPY relaymeter /usr/local/bin/relaymeter
EXPOSE 28091
HEALTHCHECK --interval=30s --timeout=3s --start-period=5s \
  CMD curl -fsS http://127.0.0.1:28091/healthz || exit 1
ENTRYPOINT ["/usr/local/bin/relaymeter"]
