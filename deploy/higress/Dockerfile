FROM higress-registry.cn-hangzhou.cr.aliyuncs.com/higress/all-in-one:2.2.6@sha256:3e7de95ac088a0c86a78b9dd236e9cd1e970163f25a6c092ab4589c993073b87
COPY request-identity.yaml /opt/data/defaultConfig/envoyfilters/doorhandle-business-request-identity.yaml
# deploy/mcp/configure.py writes only model and MCP routes into the optional gateway volume.
RUN rm -f /opt/data/defaultConfig/ingresses/higress-console.yaml \
          /opt/data/defaultConfig/ingresses/doorhandle.yaml
