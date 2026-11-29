FROM nginx:1.30-alpine@sha256:901e593c95dc85f5a729f5765516321366ef4ac401821431d408897e95287d0a AS headers
RUN apk add --no-cache build-base pcre2-dev zlib-dev openssl-dev curl \
    && curl -fsSL --retry 3 --retry-all-errors --connect-timeout 10 --max-time 90 "https://nginx.org/download/nginx-${NGINX_VERSION}.tar.gz" -o /tmp/nginx.tar.gz \
    && tar xzf /tmp/nginx.tar.gz -C /tmp \
    && curl -fsSL --retry 3 --retry-all-errors --connect-timeout 10 --max-time 90 https://github.com/openresty/headers-more-nginx-module/archive/refs/tags/v0.37.tar.gz -o /tmp/headers.tar.gz \
    && tar xzf /tmp/headers.tar.gz -C /tmp \
    && cd "/tmp/nginx-${NGINX_VERSION}" \
    && ./configure --with-compat --add-dynamic-module=/tmp/headers-more-nginx-module-0.37 \
    && make modules

FROM nginx:1.30-alpine@sha256:901e593c95dc85f5a729f5765516321366ef4ac401821431d408897e95287d0a
COPY --from=headers /tmp/nginx-*/objs/ngx_http_headers_more_filter_module.so /etc/nginx/modules/
RUN sed -i '1i load_module /etc/nginx/modules/ngx_http_headers_more_filter_module.so;' /etc/nginx/nginx.conf
COPY docker/nginx/default.conf /etc/nginx/conf.d/default.conf
COPY docker/nginx/static/ /usr/share/nginx/html/static/
COPY docs/ /usr/share/nginx/html/documentation/
COPY docs/img/screen-sketches.svg /usr/share/nginx/html/static/img/screen-sketches.svg
