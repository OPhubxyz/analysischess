FROM node:22-slim

RUN apt-get update && apt-get install -y --no-install-recommends curl ca-certificates tar && rm -rf /var/lib/apt/lists/*

WORKDIR /app
COPY package.json setup-stockfish.js server.js ./
COPY public ./public

RUN node setup-stockfish.js

ENV PORT=3000
EXPOSE 3000
CMD ["node", "server.js"]
