import { mkdir, writeFile } from "node:fs/promises";
import { deflateSync } from "node:zlib";

const outputDirectory = new URL("../src/main/resources/static/icons/", import.meta.url);
const supersampling = 2;
const colors = {
  brand: [21, 94, 117, 255],
  paper: [255, 255, 255, 255],
  line: [183, 205, 215, 255],
  accent: [217, 168, 84, 255],
  success: [59, 145, 104, 255],
};

function roundedRectangle(pixels, width, height, x, y, rectangleWidth, rectangleHeight, radius, color) {
  const left = Math.max(0, Math.floor(x));
  const right = Math.min(width, Math.ceil(x + rectangleWidth));
  const top = Math.max(0, Math.floor(y));
  const bottom = Math.min(height, Math.ceil(y + rectangleHeight));
  const cornerRadius = Math.min(radius, rectangleWidth / 2, rectangleHeight / 2);

  for (let py = top; py < bottom; py++) {
    for (let px = left; px < right; px++) {
      const nearestX = Math.max(x + cornerRadius, Math.min(px + 0.5, x + rectangleWidth - cornerRadius));
      const nearestY = Math.max(y + cornerRadius, Math.min(py + 0.5, y + rectangleHeight - cornerRadius));
      const distanceX = px + 0.5 - nearestX;
      const distanceY = py + 0.5 - nearestY;
      if (distanceX * distanceX + distanceY * distanceY <= cornerRadius * cornerRadius) {
        setPixel(pixels, width, height, px, py, color);
      }
    }
  }
}

function setPixel(pixels, width, height, x, y, color) {
  if (x < 0 || y < 0 || x >= width || y >= height) {
    return;
  }
  const offset = (y * width + x) * 4;
  pixels[offset] = color[0];
  pixels[offset + 1] = color[1];
  pixels[offset + 2] = color[2];
  pixels[offset + 3] = color[3];
}

function line(pixels, width, height, x1, y1, x2, y2, thickness, color) {
  const radius = thickness / 2;
  const minX = Math.max(0, Math.floor(Math.min(x1, x2) - radius));
  const maxX = Math.min(width, Math.ceil(Math.max(x1, x2) + radius));
  const minY = Math.max(0, Math.floor(Math.min(y1, y2) - radius));
  const maxY = Math.min(height, Math.ceil(Math.max(y1, y2) + radius));
  const deltaX = x2 - x1;
  const deltaY = y2 - y1;
  const lengthSquared = deltaX * deltaX + deltaY * deltaY;

  for (let py = minY; py < maxY; py++) {
    for (let px = minX; px < maxX; px++) {
      const along = lengthSquared === 0
        ? 0
        : Math.max(0, Math.min(1, ((px + 0.5 - x1) * deltaX + (py + 0.5 - y1) * deltaY) / lengthSquared));
      const closestX = x1 + along * deltaX;
      const closestY = y1 + along * deltaY;
      const distanceX = px + 0.5 - closestX;
      const distanceY = py + 0.5 - closestY;
      if (distanceX * distanceX + distanceY * distanceY <= radius * radius) {
        setPixel(pixels, width, height, px, py, color);
      }
    }
  }
}

function circle(pixels, width, height, centerX, centerY, radius, color) {
  const top = Math.max(0, Math.floor(centerY - radius));
  const bottom = Math.min(height, Math.ceil(centerY + radius));
  const left = Math.max(0, Math.floor(centerX - radius));
  const right = Math.min(width, Math.ceil(centerX + radius));
  const radiusSquared = radius * radius;

  for (let py = top; py < bottom; py++) {
    for (let px = left; px < right; px++) {
      const deltaX = px + 0.5 - centerX;
      const deltaY = py + 0.5 - centerY;
      if (deltaX * deltaX + deltaY * deltaY <= radiusSquared) {
        setPixel(pixels, width, height, px, py, color);
      }
    }
  }
}

function drawIcon(size) {
  const pixelScale = (size / 512) * supersampling;
  const width = size * supersampling;
  const height = width;
  const pixels = Buffer.alloc(width * height * 4);
  const shape = (x, y, w, h, radius, color) =>
    roundedRectangle(pixels, width, height, x * pixelScale, y * pixelScale, w * pixelScale, h * pixelScale, radius * pixelScale, color);
  const stroke = (x1, y1, x2, y2, thickness, color) =>
    line(pixels, width, height, x1 * pixelScale, y1 * pixelScale, x2 * pixelScale, y2 * pixelScale, thickness * pixelScale, color);

  pixels.fill(0);
  shape(0, 0, 512, 512, 0, colors.brand);
  shape(104, 64, 304, 384, 26, colors.paper);
  shape(145, 111, 116, 22, 11, colors.brand);
  shape(145, 166, 204, 14, 7, colors.line);
  shape(145, 208, 142, 14, 7, colors.line);
  shape(145, 250, 188, 14, 7, colors.line);
  shape(145, 292, 116, 14, 7, colors.line);
  shape(145, 356, 92, 14, 7, colors.line);
  shape(258, 345, 90, 38, 13, [231, 242, 235, 255]);
  circle(pixels, width, height, 348 * pixelScale, 364 * pixelScale, 29 * pixelScale, colors.success);
  stroke(335, 364, 345, 374, 7, colors.paper);
  stroke(345, 374, 363, 352, 7, colors.paper);

  const downsampled = Buffer.alloc(size * size * 4);
  const sampleCount = supersampling * supersampling;
  for (let y = 0; y < size; y++) {
    for (let x = 0; x < size; x++) {
      let red = 0;
      let green = 0;
      let blue = 0;
      let alpha = 0;
      for (let sampleY = 0; sampleY < supersampling; sampleY++) {
        for (let sampleX = 0; sampleX < supersampling; sampleX++) {
          const sampleOffset = (((y * supersampling + sampleY) * width) + x * supersampling + sampleX) * 4;
          red += pixels[sampleOffset];
          green += pixels[sampleOffset + 1];
          blue += pixels[sampleOffset + 2];
          alpha += pixels[sampleOffset + 3];
        }
      }
      const outputOffset = (y * size + x) * 4;
      downsampled[outputOffset] = Math.round(red / sampleCount);
      downsampled[outputOffset + 1] = Math.round(green / sampleCount);
      downsampled[outputOffset + 2] = Math.round(blue / sampleCount);
      downsampled[outputOffset + 3] = Math.round(alpha / sampleCount);
    }
  }
  return downsampled;
}

const crcTable = new Uint32Array(256);
for (let index = 0; index < crcTable.length; index++) {
  let value = index;
  for (let bit = 0; bit < 8; bit++) {
    value = value & 1 ? 0xedb88320 ^ (value >>> 1) : value >>> 1;
  }
  crcTable[index] = value >>> 0;
}

function crc32(buffer) {
  let crc = 0xffffffff;
  for (const byte of buffer) {
    crc = crcTable[(crc ^ byte) & 0xff] ^ (crc >>> 8);
  }
  return (crc ^ 0xffffffff) >>> 0;
}

function pngChunk(type, data) {
  const name = Buffer.from(type, "ascii");
  const length = Buffer.alloc(4);
  length.writeUInt32BE(data.length);
  const checksum = Buffer.alloc(4);
  checksum.writeUInt32BE(crc32(Buffer.concat([name, data])));
  return Buffer.concat([length, name, data, checksum]);
}

function encodePng(size, pixels) {
  const rowLength = size * 4;
  const raw = Buffer.alloc((rowLength + 1) * size);
  for (let y = 0; y < size; y++) {
    const rowStart = y * (rowLength + 1);
    raw[rowStart] = 0;
    pixels.copy(raw, rowStart + 1, y * rowLength, (y + 1) * rowLength);
  }

  const header = Buffer.alloc(13);
  header.writeUInt32BE(size, 0);
  header.writeUInt32BE(size, 4);
  header[8] = 8;
  header[9] = 6;

  return Buffer.concat([
    Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]),
    pngChunk("IHDR", header),
    pngChunk("IDAT", deflateSync(raw, { level: 9 })),
    pngChunk("IEND", Buffer.alloc(0)),
  ]);
}

await mkdir(outputDirectory, { recursive: true });

const outputIcons = [
  ["icon-192.png", 192],
  ["icon-512.png", 512],
  ["icon-maskable-512.png", 512],
  ["apple-touch-icon.png", 180],
  ["favicon-32.png", 32],
];

for (const [fileName, size] of outputIcons) {
  await writeFile(new URL(fileName, outputDirectory), encodePng(size, drawIcon(size)));
}
