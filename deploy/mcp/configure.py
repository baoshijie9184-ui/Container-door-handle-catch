"""Generate our standalone Higress resources; never include provider keys or prompts.

Resource format follows Apache-2.0 Higress standalone 2.2.5 defaults.
https://github.com/higress-group/higress-standalone
"""
import ipaddress
import os
import re
from pathlib import Path
from urllib.parse import urlsplit
import yaml


def resource(kind, name, spec=None, api='networking.k8s.io/v1'):
    value = {'apiVersion': api, 'kind': kind, 'metadata': {'name': name, 'namespace': 'higress-system',
        'creationTimestamp': '2000-01-01T00:00:00Z', 'resourceVersion': '1'}}
    if spec is not None:
        value['spec'] = spec
    return value


def fixed_proxy(value):
    address = urlsplit(value)
    if address.scheme != 'http' or address.username or address.password or address.query or address.fragment or address.path not in ('', '/') or not address.port:
        raise ValueError('A fixed HTTP CONNECT proxy without credentials is required')
    return str(ipaddress.ip_address(address.hostname)), address.port


def configure(root, env):
    root = Path(root)
    key = env['AGENT_MCP_GATEWAY_KEY']
    if len(key) < 32:
        raise ValueError('MCP gateway key must contain at least 32 characters')
    def write(folder, name, value):
        target = root / folder / (name + '.yaml')
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(yaml.safe_dump(value, sort_keys=False), encoding='utf-8')
    # Remove the default catch-all console route; management UI stays disabled.
    (root / 'ingresses/higress-console.yaml').unlink(missing_ok=True)
    # Retire the former 8080 business catch-all if this is an existing owned volume.
    (root / 'ingresses/doorhandle.yaml').unlink(missing_ok=True)
    registries = [{'name': 'mcp-runner', 'type': 'dns', 'domain': 'mcp-runner.ai.internal', 'port': 8080}]
    def ingress(name, destination, path, annotations=None):
        value = resource('Ingress', name, {'ingressClassName': 'higress', 'rules': [{'http': {'paths': [{
            'path': path, 'pathType': 'ImplementationSpecific' if annotations else 'Prefix',
            'backend': {'resource': {'apiGroup': 'networking.higress.io', 'kind': 'McpBridge', 'name': 'default'}}}]}}]})
        value['metadata']['annotations'] = {'higress.io/destination': destination, 'higress.io/timeout': '65',
            'higress.io/proxy-next-upstream-tries': '0', **(annotations or {})}
        write('ingresses', name, value)
    ingress('mcp-fetch', 'mcp-runner.dns', '/mcp/fetch')
    defaults = {'openai': 'https://api.openai.com/v1', 'deepseek': 'https://api.deepseek.com',
                'dashscope': 'https://dashscope.aliyuncs.com/compatible-mode/v1',
                'gemini': 'https://generativelanguage.googleapis.com'}
    proxy = env.get('AI_GATEWAY_MODEL_PROXY_URL', '')
    proxy_address = None
    if proxy:
        address, port = fixed_proxy(proxy)
        proxy_address = {'socket_address': {'address': address, 'port_value': port}}
    proxy_patches = []
    proxy_cluster = 'doorhandle-model-connect-proxy'
    if proxy_address:
        proxy_patches.append({'applyTo': 'CLUSTER', 'match': {'context': 'GATEWAY'}, 'patch': {
            'operation': 'ADD', 'value': {'name': proxy_cluster, 'type': 'STATIC', 'connect_timeout': '10s',
                'load_assignment': {'cluster_name': proxy_cluster, 'endpoints': [{'lb_endpoints': [
                    {'endpoint': {'address': proxy_address}}]}]},
                'typed_extension_protocol_options': {'envoy.extensions.upstreams.http.v3.HttpProtocolOptions': {
                    '@type': 'type.googleapis.com/envoy.extensions.upstreams.http.v3.HttpProtocolOptions',
                    'explicit_http_config': {'http_protocol_options': {}}}}}}})
    for index, (provider, default) in enumerate(defaults.items()):
        url = urlsplit(env.get(provider.upper() + '_BASE_URL', default))
        if url.scheme != 'https' or not url.hostname or url.username or url.password or url.query or url.fragment:
            raise ValueError('HTTPS model upstream without embedded credentials is required')
        registries.append({'name': provider, 'type': 'dns', 'domain': url.hostname, 'port': url.port or 443})
        ingress('llm-' + provider, provider + '.dns', '/llm/' + provider + '(/|$)(.*)', {
            'higress.io/use-regex': 'true', 'higress.io/rewrite-target': '/$2',
            'higress.io/upstream-vhost': url.hostname, 'higress.io/backend-protocol': 'HTTPS'})
        if proxy_address:
            # Higress bundles TCP proxy tunneling, but not the http_11_proxy transport socket.
            # Encrypt to the real provider before a fixed loopback listener encapsulates TLS in CONNECT.
            name = f'outbound|{url.port or 443}||{provider}.dns'
            # 18443 belongs to Higress's bundled controller; reserve a separate loopback range.
            local_address = {'socket_address': {'address': '127.0.0.1', 'port_value': 28443 + index}}
            cluster = {'name': name, 'type': 'STATIC', 'connect_timeout': '10s',
                'load_assignment': {'cluster_name': name, 'endpoints': [{'lb_endpoints': [{
                    'endpoint': {'address': local_address}}]}]},
                'transport_socket': {'name': 'envoy.transport_sockets.tls', 'typed_config': {
                        '@type': 'type.googleapis.com/envoy.extensions.transport_sockets.tls.v3.UpstreamTlsContext', 'sni': url.hostname,
                        'common_tls_context': {'validation_context': {'trusted_ca': {'filename': '/etc/ssl/certs/ca-certificates.crt'},
                            'match_typed_subject_alt_names': [{'san_type': 'DNS', 'matcher': {'exact': url.hostname}}]}}}}}
            listener = {'name': 'doorhandle-model-connect-' + provider, 'address': local_address,
                'filter_chains': [{'filters': [{'name': 'envoy.filters.network.tcp_proxy', 'typed_config': {
                    '@type': 'type.googleapis.com/envoy.extensions.filters.network.tcp_proxy.v3.TcpProxy',
                    'stat_prefix': 'model_connect_' + provider, 'cluster': proxy_cluster,
                    'tunneling_config': {'hostname': f'{url.hostname}:{url.port or 443}'}}}]}]}
            # EnvoyFilter REPLACE is defined only for filters, not clusters. Remove the generated
            # cluster and add its fixed equivalent so an inherited EDS/TLS field cannot survive a merge.
            proxy_patches.extend([
                {'applyTo': 'CLUSTER', 'match': {'context': 'GATEWAY', 'cluster': {'name': name}}, 'patch': {'operation': 'REMOVE'}},
                {'applyTo': 'CLUSTER', 'match': {'context': 'GATEWAY'}, 'patch': {'operation': 'ADD', 'value': cluster}},
                {'applyTo': 'LISTENER', 'match': {'context': 'GATEWAY'}, 'patch': {'operation': 'ADD', 'value': listener}}])
    if proxy_patches:
        write('envoyfilters', 'doorhandle-model-proxy', resource('EnvoyFilter', 'doorhandle-model-proxy',
            {'configPatches': proxy_patches}, 'networking.istio.io/v1alpha3'))
    else:
        (root / 'envoyfilters/doorhandle-model-proxy.yaml').unlink(missing_ok=True)
    trace_host = env.get('AI_GATEWAY_OTEL_HOST', '')
    if trace_host:
        if not re.fullmatch(r'[a-zA-Z0-9](?:[a-zA-Z0-9.-]{0,251}[a-zA-Z0-9])?', trace_host):
            raise ValueError('A fixed internal OpenTelemetry DNS host is required')
        registries.append({'name': 'doorhandle-traces', 'type': 'dns', 'domain': trace_host, 'port': 4317, 'protocol': 'GRPC'})
    write('mcpbridges', 'default', resource('McpBridge', 'default', {'registries': registries}, 'networking.higress.io/v1'))
    # Load the bundled, versioned plugin from the all-in-one image, without registry downloads.
    write('wasmplugins', 'mcp-key-auth', resource('WasmPlugin', 'mcp-key-auth', {
        'url': 'http://127.0.0.1:8002/plugins/key-auth/2.0.0/plugin.wasm',
        'phase': 'AUTHN', 'priority': 310, 'defaultConfigDisable': False,
        'defaultConfig': {'global_auth': False, 'in_header': True, 'in_query': False,
            'keys': ['x-mcp-gateway-key'], 'consumers': [{'name': 'doorhandle-backend', 'credential': key}]},
        'matchRules': [{'ingress': ['mcp-fetch'], 'config': {'allow': ['doorhandle-backend']}}]
    }, 'extensions.higress.io/v1alpha1'))
    target = root / 'configmaps/higress-config.yaml'
    config = yaml.safe_load(target.read_text())
    gateway = yaml.safe_load(config['data'].get('higress', '{}')) or {}
    gateway['tracing'] = ({'enable': True, 'sampling': 100, 'timeout': 2000,
        'opentelemetry': {'service': 'doorhandle-traces.dns', 'port': 4317}} if trace_host else {'enable': False})
    config['data']['higress'] = yaml.safe_dump(gateway, sort_keys=False)
    mesh = yaml.safe_load(config['data']['mesh'])
    # Omit path/query, headers, bodies, tokens and AI log filter state.
    mesh['accessLogFormat'] = '{"route":"%ROUTE_NAME%","status":"%RESPONSE_CODE%","duration_ms":"%DURATION%","request_id":"%REQ(X-REQUEST-ID)%"}\n'
    config['data']['mesh'] = yaml.safe_dump(mesh, sort_keys=False)
    write('configmaps', 'higress-config', config)
    deny = Path(env.get('MCP_EGRESS_CONFIG', '/egress/server-deny.conf'))
    deny.parent.mkdir(parents=True, exist_ok=True)
    addresses = [str(ipaddress.ip_address(value.strip())) for value in env['MCP_SERVER_PUBLIC_IPS'].split(',')]
    rules = 'acl server_dst dst ' + ' '.join(addresses) + '\n'
    if env.get('MCP_EGRESS_PARENT_PROXY_URL'):
        host, port = fixed_proxy(env['MCP_EGRESS_PARENT_PROXY_URL'])
        rules += f'cache_peer {host} parent {port} 0 no-query default proxy-only\nnever_direct allow all\n'
    deny.write_text(rules)


if __name__ == '__main__':
    configure('/data', os.environ)
