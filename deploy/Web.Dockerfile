FROM nginx:alpine
COPY --chown=101:101 web/dist /usr/share/nginx/html
COPY --chown=101:101 deploy/nginx.conf /etc/nginx/nginx.conf
USER 101
ENTRYPOINT ["nginx","-g","daemon off;"]
