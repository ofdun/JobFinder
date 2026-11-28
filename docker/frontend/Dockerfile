FROM node:22-alpine AS build
WORKDIR /app
COPY JobFinder-front/package*.json ./
RUN npm ci
COPY JobFinder-front/ ./
ARG APP_BASE=/legacy/
ARG API_BASE=/api/v1
RUN VITE_BASE_PATH=$APP_BASE VITE_API_BASE_URL=$API_BASE npm run build
FROM nginx:1.30-alpine
COPY docker/frontend/default.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist/ /usr/share/nginx/html/legacy/
COPY docker/nginx/static/ /usr/share/nginx/html/static/
COPY docker/nginx/static/index.html /usr/share/nginx/html/index.html
ARG STATIC_BASE=/static/
RUN sed -i "s|/static/|$STATIC_BASE|g" /usr/share/nginx/html/index.html
