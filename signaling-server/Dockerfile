FROM node:22-alpine

ENV NODE_ENV=production
ENV DIRECTORY_DATA_FILE=/app/data/directory.json
WORKDIR /app

COPY package*.json ./
RUN npm install --omit=dev --no-audit --no-fund

RUN mkdir -p /app/data && chown node:node /app/data
COPY --chown=node:node server.js ./server.js
USER node

EXPOSE 8080
CMD ["node", "server.js"]
