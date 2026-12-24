import { useEffect, useRef, useState, type PointerEvent } from 'react';
import * as THREE from 'three';

interface CosmicPlanetSceneProps {
  isSuperOver: boolean;
  stageNumber: number | null;
}

interface Fragment {
  mesh: THREE.Mesh;
  origin: THREE.Vector3;
  direction: THREE.Vector3;
  rotation: THREE.Euler;
}

interface TrailSprite {
  canvas: HTMLCanvasElement;
  width: number;
  height: number;
  headX: number;
  centerY: number;
}

interface BurstVector {
  directionX: number;
  directionY: number;
  depth: number;
  speed: number;
  curve: number;
  rotation: number;
  spin: number;
  size: number;
  delay: number;
  color: string;
  dotSprite?: HTMLCanvasElement;
  dotSpriteSize?: number;
  trailSprite?: TrailSprite;
  trailAngle?: number;
}

interface BurstSymbol extends BurstVector {
  symbol: string;
  tilt: number;
  sprite?: HTMLCanvasElement;
  spriteSize?: number;
}

function createPlanetTexture(initialSeed: number): THREE.CanvasTexture {
  const canvas = document.createElement('canvas');
  canvas.width = 512;
  canvas.height = 256;
  const context = canvas.getContext('2d');

  if (!context) {
    throw new Error('Canvas 2D context is unavailable for the planet texture.');
  }

  const background = context.createLinearGradient(0, 0, canvas.width, canvas.height);
  background.addColorStop(0, '#351261');
  background.addColorStop(0.48, '#5424a8');
  background.addColorStop(1, '#170d38');
  context.fillStyle = background;
  context.fillRect(0, 0, canvas.width, canvas.height);

  let seed = initialSeed;
  const random = () => {
    seed = (seed * 16807) % 2147483647;
    return (seed - 1) / 2147483646;
  };

  for (let index = 0; index < 70; index += 1) {
    const x = random() * canvas.width;
    const y = random() * canvas.height;
    const radius = 8 + random() * 40;
    const glow = context.createRadialGradient(x, y, 0, x, y, radius);
    glow.addColorStop(0, index % 3 === 0 ? 'rgba(236, 49, 207, .52)' : 'rgba(185, 164, 255, .36)');
    glow.addColorStop(1, 'rgba(84, 36, 228, 0)');
    context.fillStyle = glow;
    context.fillRect(x - radius, y - radius, radius * 2, radius * 2);
  }

  context.globalAlpha = 0.3;
  context.lineWidth = 2;
  for (let index = 0; index < 18; index += 1) {
    const x = random() * canvas.width;
    const y = random() * canvas.height;
    context.beginPath();
    context.moveTo(x, y);
    context.bezierCurveTo(
      x + random() * 80 - 40,
      y + random() * 45 - 22,
      x + random() * 100 - 50,
      y + random() * 45 - 22,
      x + random() * 100 - 50,
      y + random() * 60 - 30,
    );
    context.strokeStyle = index % 2 === 0 ? '#d2c2ff' : '#ec31cf';
    context.stroke();
  }
  context.globalAlpha = 1;

  const texture = new THREE.CanvasTexture(canvas);
  texture.colorSpace = THREE.SRGBColorSpace;
  texture.anisotropy = 4;
  return texture;
}

function createCoreSurfaceTexture(): THREE.CanvasTexture {
  const canvas = document.createElement('canvas');
  canvas.width = 512;
  canvas.height = 256;
  const context = canvas.getContext('2d');

  if (!context) {
    throw new Error('Canvas 2D context is unavailable for the planet core texture.');
  }

  const sunrise = context.createLinearGradient(0, 0, 0, canvas.height);
  sunrise.addColorStop(0, '#ffe3a6');
  sunrise.addColorStop(0.18, '#fa9032');
  sunrise.addColorStop(0.4, '#ec31cf');
  sunrise.addColorStop(0.64, '#8424fc');
  sunrise.addColorStop(0.86, '#3c249c');
  sunrise.addColorStop(1, '#170d38');
  context.fillStyle = sunrise;
  context.fillRect(0, 0, canvas.width, canvas.height);

  const hotSpot = context.createRadialGradient(176, 118, 0, 176, 118, 212);
  hotSpot.addColorStop(0, 'rgba(255, 252, 240, .96)');
  hotSpot.addColorStop(0.18, 'rgba(255, 218, 146, .78)');
  hotSpot.addColorStop(0.46, 'rgba(250, 144, 50, .38)');
  hotSpot.addColorStop(1, 'rgba(250, 144, 50, 0)');
  context.fillStyle = hotSpot;
  context.fillRect(0, 0, canvas.width, canvas.height);

  context.globalCompositeOperation = 'lighter';
  let seed = 9137;
  const random = () => {
    seed = (seed * 16807) % 2147483647;
    return (seed - 1) / 2147483646;
  };
  for (let index = 0; index < 90; index += 1) {
    const x = random() * canvas.width;
    const y = random() * canvas.height;
    const radius = 0.6 + random() * 2.6;
    const sparkle = context.createRadialGradient(x, y, 0, x, y, radius * 4);
    sparkle.addColorStop(0, index % 3 === 0 ? 'rgba(255, 252, 240, .96)' : 'rgba(255, 214, 138, .78)');
    sparkle.addColorStop(0.36, index % 3 === 0 ? 'rgba(236, 49, 207, .5)' : 'rgba(250, 144, 50, .42)');
    sparkle.addColorStop(1, 'rgba(132, 36, 252, 0)');
    context.fillStyle = sparkle;
    context.fillRect(x - radius * 4, y - radius * 4, radius * 8, radius * 8);
  }
  context.globalCompositeOperation = 'source-over';

  const texture = new THREE.CanvasTexture(canvas);
  texture.colorSpace = THREE.SRGBColorSpace;
  texture.anisotropy = 4;
  return texture;
}

function createCoreGlowTexture(): THREE.CanvasTexture {
  const canvas = document.createElement('canvas');
  canvas.width = 256;
  canvas.height = 256;
  const context = canvas.getContext('2d');

  if (!context) {
    throw new Error('Canvas 2D context is unavailable for the planet core glow.');
  }

  const glow = context.createRadialGradient(128, 128, 0, 128, 128, 128);
  glow.addColorStop(0, 'rgba(255, 252, 240, .98)');
  glow.addColorStop(0.1, 'rgba(255, 227, 166, .92)');
  glow.addColorStop(0.26, 'rgba(250, 144, 50, .7)');
  glow.addColorStop(0.46, 'rgba(236, 49, 207, .44)');
  glow.addColorStop(0.68, 'rgba(132, 36, 252, .2)');
  glow.addColorStop(1, 'rgba(60, 36, 156, 0)');
  context.fillStyle = glow;
  context.fillRect(0, 0, 256, 256);

  const texture = new THREE.CanvasTexture(canvas);
  texture.colorSpace = THREE.SRGBColorSpace;
  return texture;
}

function createCracks(): THREE.Group {
  const cracks = new THREE.Group();
  const material = new THREE.LineBasicMaterial({
    color: '#ffc0f4',
    transparent: true,
    opacity: 0,
    depthWrite: false,
  });

  for (let lineIndex = 0; lineIndex < 7; lineIndex += 1) {
    const points: THREE.Vector3[] = [];
    const longitude = (lineIndex / 7) * Math.PI * 2;
    for (let step = 0; step <= 18; step += 1) {
      const latitude = 0.16 + (step / 18) * (Math.PI - 0.32);
      const fracturedLongitude = longitude + Math.sin(step * 1.9 + lineIndex) * 0.035;
      points.push(new THREE.Vector3(
        Math.sin(latitude) * Math.cos(fracturedLongitude) * 1.49,
        Math.cos(latitude) * 1.49,
        Math.sin(latitude) * Math.sin(fracturedLongitude) * 1.49,
      ));
    }

    const geometry = new THREE.BufferGeometry().setFromPoints(points);
    cracks.add(new THREE.Line(geometry, material));
  }

  cracks.userData.material = material;
  return cracks;
}

function createFragmentGeometry(
  vertices: [THREE.Vector3, THREE.Vector3, THREE.Vector3],
  radius: number,
  subdivisions: number,
): { geometry: THREE.BufferGeometry; center: THREE.Vector3 } {
  const center = vertices[0].clone().add(vertices[1]).add(vertices[2]).multiplyScalar(1 / 3);
  const points = new Map<string, number>();
  const positions: number[] = [];
  const uvs: number[] = [];
  const indices: number[] = [];

  const pointIndex = (firstWeight: number, secondWeight: number) => {
    const key = `${firstWeight}:${secondWeight}`;
    const existing = points.get(key);
    if (existing !== undefined) return existing;

    const thirdWeight = subdivisions - firstWeight - secondWeight;
    const point = vertices[0].clone()
      .multiplyScalar(thirdWeight / subdivisions)
      .addScaledVector(vertices[1], firstWeight / subdivisions)
      .addScaledVector(vertices[2], secondWeight / subdivisions)
      .normalize()
      .multiplyScalar(radius);
    const index = positions.length / 3;
    positions.push(point.x - center.x, point.y - center.y, point.z - center.z);
    const u = Math.atan2(point.z, point.x) / (Math.PI * 2) + 0.5;
    const v = Math.acos(THREE.MathUtils.clamp(point.y / radius, -1, 1)) / Math.PI;
    uvs.push(u, 1 - v);
    points.set(key, index);
    return index;
  };

  for (let firstWeight = 0; firstWeight < subdivisions; firstWeight += 1) {
    for (let secondWeight = 0; secondWeight < subdivisions - firstWeight; secondWeight += 1) {
      indices.push(
        pointIndex(firstWeight, secondWeight),
        pointIndex(firstWeight + 1, secondWeight),
        pointIndex(firstWeight, secondWeight + 1),
      );
      if (firstWeight + secondWeight < subdivisions - 1) {
        indices.push(
          pointIndex(firstWeight + 1, secondWeight),
          pointIndex(firstWeight + 1, secondWeight + 1),
          pointIndex(firstWeight, secondWeight + 1),
        );
      }
    }
  }

  const geometry = new THREE.BufferGeometry();
  geometry.setAttribute('position', new THREE.Float32BufferAttribute(positions, 3));
  geometry.setAttribute('uv', new THREE.Float32BufferAttribute(uvs, 2));
  geometry.setIndex(indices);
  geometry.computeVertexNormals();
  return { geometry, center };
}

function addSegment(
  parent: THREE.Group,
  material: THREE.Material,
  start: THREE.Vector3,
  end: THREE.Vector3,
  radius: number,
): THREE.Mesh {
  const direction = end.clone().sub(start);
  const mesh = new THREE.Mesh(
    new THREE.CapsuleGeometry(radius, Math.max(0.02, direction.length() - radius * 2), 5, 8),
    material,
  );
  mesh.position.copy(start).add(end).multiplyScalar(0.5);
  mesh.quaternion.setFromUnitVectors(new THREE.Vector3(0, 1, 0), direction.normalize());
  parent.add(mesh);
  return mesh;
}

function createAstronaut(): THREE.Group {
  const astronaut = new THREE.Group();
  const suit = new THREE.MeshStandardMaterial({
    color: '#f9fafe',
    roughness: 0.32,
    metalness: 0.16,
  });
  const suitShade = new THREE.MeshStandardMaterial({
    color: '#b9a4ff',
    roughness: 0.42,
    metalness: 0.12,
  });
  const visor = new THREE.MeshPhysicalMaterial({
    color: '#171127',
    roughness: 0.12,
    metalness: 0.42,
    clearcoat: 1,
    clearcoatRoughness: 0.08,
  });
  const accent = new THREE.MeshStandardMaterial({
    color: '#ec31cf',
    emissive: '#6c3cfc',
    emissiveIntensity: 0.35,
    roughness: 0.34,
  });

  const torso = new THREE.Mesh(new THREE.SphereGeometry(0.31, 24, 20), suit);
  torso.scale.set(1.05, 1.2, 0.82);
  torso.position.set(0, 1.28, 0.14);
  astronaut.add(torso);

  const backpack = new THREE.Mesh(new THREE.BoxGeometry(0.48, 0.5, 0.22), suitShade);
  backpack.position.set(0, 1.29, -0.13);
  backpack.rotation.x = -0.12;
  astronaut.add(backpack);

  const chestPanel = new THREE.Mesh(new THREE.BoxGeometry(0.26, 0.2, 0.045), accent);
  chestPanel.position.set(0, 1.33, 0.405);
  astronaut.add(chestPanel);

  const helmet = new THREE.Mesh(new THREE.SphereGeometry(0.39, 32, 24), suit);
  helmet.scale.set(1.02, 0.92, 0.9);
  helmet.position.set(0, 1.83, 0.14);
  astronaut.add(helmet);

  const helmetVisor = new THREE.Mesh(new THREE.SphereGeometry(0.31, 32, 20), visor);
  helmetVisor.scale.set(1.04, 0.82, 0.34);
  helmetVisor.position.set(0, 1.84, 0.445);
  astronaut.add(helmetVisor);

  const visorGlint = new THREE.Mesh(
    new THREE.SphereGeometry(0.07, 12, 10),
    new THREE.MeshBasicMaterial({ color: '#d9c8ff', transparent: true, opacity: 0.78 }),
  );
  visorGlint.scale.set(0.72, 1.3, 0.22);
  visorGlint.position.set(-0.15, 1.98, 0.551);
  astronaut.add(visorGlint);

  const visorGlintSmall = new THREE.Mesh(
    new THREE.SphereGeometry(0.035, 10, 8),
    new THREE.MeshBasicMaterial({ color: '#fff3d4', transparent: true, opacity: 0.72 }),
  );
  visorGlintSmall.scale.set(0.7, 1.5, 0.18);
  visorGlintSmall.position.set(0.15, 1.9, 0.548);
  astronaut.add(visorGlintSmall);

  const helmetBand = new THREE.Mesh(
    new THREE.TorusGeometry(0.365, 0.025, 8, 48),
    suitShade,
  );
  helmetBand.position.set(0, 1.83, 0.18);
  astronaut.add(helmetBand);

  const waistSeal = new THREE.Mesh(new THREE.BoxGeometry(0.4, 0.075, 0.12), suitShade);
  waistSeal.position.set(0, 1.02, 0.27);
  astronaut.add(waistSeal);

  const controlLight = new THREE.MeshStandardMaterial({
    color: '#fff1d2',
    emissive: '#ff8a4c',
    emissiveIntensity: 0.8,
    roughness: 0.28,
  });
  for (const x of [-0.07, 0, 0.07]) {
    const indicator = new THREE.Mesh(new THREE.SphereGeometry(0.018, 8, 6), controlLight);
    indicator.position.set(x, 1.35, 0.438);
    astronaut.add(indicator);
  }

  const shoulderLeft = new THREE.Vector3(-0.29, 1.43, 0.1);
  const elbowLeft = new THREE.Vector3(-0.5, 1.12, 0.48);
  const handLeft = new THREE.Vector3(-0.48, 0.94, 0.74);
  const shoulderRight = new THREE.Vector3(0.29, 1.43, 0.1);
  const elbowRight = new THREE.Vector3(0.5, 1.12, 0.48);
  const handRight = new THREE.Vector3(0.48, 0.94, 0.74);
  addSegment(astronaut, suit, shoulderLeft, elbowLeft, 0.105);
  addSegment(astronaut, suit, elbowLeft, handLeft, 0.085);
  addSegment(astronaut, suit, shoulderRight, elbowRight, 0.105);
  addSegment(astronaut, suit, elbowRight, handRight, 0.085);

  for (const [x, y, z] of [
    [-0.29, 1.43, 0.1],
    [-0.5, 1.12, 0.48],
    [0.29, 1.43, 0.1],
    [0.5, 1.12, 0.48],
  ]) {
    const joint = new THREE.Mesh(new THREE.SphereGeometry(0.105, 12, 10), suitShade);
    joint.position.set(x, y, z);
    astronaut.add(joint);
  }

  const hipLeft = new THREE.Vector3(-0.16, 1.05, 0.28);
  const kneeLeft = new THREE.Vector3(-0.27, 0.8, 0.75);
  const ankleLeft = new THREE.Vector3(-0.29, 0.36, 1.05);
  const hipRight = new THREE.Vector3(0.16, 1.05, 0.28);
  const kneeRight = new THREE.Vector3(0.27, 0.8, 0.75);
  const ankleRight = new THREE.Vector3(0.29, 0.36, 1.05);
  addSegment(astronaut, suit, hipLeft, kneeLeft, 0.13);
  addSegment(astronaut, suit, kneeLeft, ankleLeft, 0.115);
  addSegment(astronaut, suit, hipRight, kneeRight, 0.13);
  addSegment(astronaut, suit, kneeRight, ankleRight, 0.115);

  for (const [x, y, z] of [
    [-0.27, 0.8, 0.75],
    [0.27, 0.8, 0.75],
  ]) {
    const knee = new THREE.Mesh(new THREE.SphereGeometry(0.125, 14, 12), suitShade);
    knee.position.set(x, y, z);
    astronaut.add(knee);
  }

  for (const [x, z] of [[-0.29, 1.05], [0.29, 1.05]]) {
    const boot = new THREE.Mesh(new THREE.SphereGeometry(0.15, 16, 12), suitShade);
    boot.scale.set(1.05, 0.64, 1.22);
    boot.position.set(x, 0.31, z + 0.04);
    astronaut.add(boot);
  }

  astronaut.scale.setScalar(0.405);
  astronaut.position.set(0, 1.395, 0);
  return astronaut;
}

const FALLBACK_MATH_SYMBOLS = ['π', '√', '∑', '∞', 'θ', '×', '÷', 'x²', '+', '−'];

function createFallbackAstronaut() {
  return (
    <svg className="team-room-planet-fallback__astronaut" viewBox="0 0 180 190" aria-hidden="true">
      <ellipse cx="92" cy="48" rx="33" ry="31" fill="#F9FAFE" />
      <ellipse cx="92" cy="50" rx="25" ry="21" fill="#171127" stroke="#B9A4FF" strokeWidth="4" />
      <path d="M80 42c8-8 16-9 24-7" fill="none" stroke="#D9C8FF" strokeWidth="3" strokeLinecap="round" />
      <path d="M67 77c14-10 38-10 51 0l6 45-30 20-31-18z" fill="#F9FAFE" stroke="#B9A4FF" strokeWidth="4" />
      <path d="m69 88-19 20-17-12m83-8 18 18 16-13" fill="none" stroke="#F9FAFE" strokeWidth="13" strokeLinecap="round" strokeLinejoin="round" />
      <path d="m75 127-15 19 29 15 11-27m13-8 16 21-28 15-12-17" fill="none" stroke="#F9FAFE" strokeWidth="17" strokeLinecap="round" strokeLinejoin="round" />
      <path d="m59 146-1 19 27 9m45-18 2 19-28 7" fill="none" stroke="#B9A4FF" strokeWidth="14" strokeLinecap="round" strokeLinejoin="round" />
      <rect x="83" y="96" width="18" height="13" rx="4" fill="#EC31CF" />
      <circle cx="92" cy="48" r="36" fill="none" stroke="#D9C8FF" strokeWidth="2" opacity=".8" />
    </svg>
  );
}

export function CosmicPlanetScene({ isSuperOver, stageNumber }: CosmicPlanetSceneProps) {
  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const explosionCanvasRef = useRef<HTMLCanvasElement | null>(null);
  const buttonRef = useRef<HTMLButtonElement | null>(null);
  const explosionStartRef = useRef<number | null>(null);
  const startExplosionLayerRef = useRef<(() => void) | null>(null);
  const explosionActiveRef = useRef(false);
  const explosionTimeoutRef = useRef<number | undefined>(undefined);
  const rotationRef = useRef({ x: -0.16, y: 0.4 });
  const pointerRef = useRef({ active: false, lastX: 0, lastY: 0, distance: 0 });
  const draggedRef = useRef(false);
  const [webglFailed, setWebglFailed] = useState(false);
  const [isExploding, setIsExploding] = useState(false);

  useEffect(() => {
    const canvas = explosionCanvasRef.current;
    const button = buttonRef.current;
    if (!canvas || !button) return undefined;

    const context = canvas.getContext('2d');
    if (!context) {
      console.warn('Viewport explosion rendering is unavailable; retaining the CSS planet effect.');
      return undefined;
    }

    const mediaQuery = window.matchMedia('(prefers-reduced-motion: reduce)');
    const duration = mediaQuery.matches ? 1.65 : 3.8;
    const colors = ['#b9a4ff', '#6c3cfc', '#8424fc', '#9c24cc', '#ec31cf', '#fa9032', '#ffd08a'];
    let seed = (Date.now() + (stageNumber ?? 1) * 131 + (isSuperOver ? 971 : 0)) % 2147483646;
    const random = () => {
      seed = (seed * 16807) % 2147483647;
      return (seed - 1) / 2147483646;
    };
    const makeVector = (minSize: number, maxSize: number): BurstVector => {
      const angle = random() * Math.PI * 2;
      return {
        directionX: Math.cos(angle),
        directionY: Math.sin(angle),
        depth: random() * 2 - 1,
        speed: 0.55 + random() * 0.85,
        curve: (random() - 0.5) * 0.32,
        rotation: random() * Math.PI * 2,
        spin: (random() - 0.5) * 5,
        size: minSize + random() * (maxSize - minSize),
        delay: random() * 0.12,
        color: colors[Math.floor(random() * colors.length)],
      };
    };

    const particleCount = mediaQuery.matches ? 64 : isSuperOver ? 190 : 148;
    const particles = Array.from({ length: particleCount }, () => makeVector(0.002, 0.0065));
    const symbolGlyphs = ['π', '√', '∑', '∞', 'θ', '×', '÷', 'x²', '+', '−'];
    const symbolCount = mediaQuery.matches ? 10 : isSuperOver ? 36 : 28;
    const symbols: BurstSymbol[] = Array.from({ length: symbolCount }, (_, index) => ({
      ...makeVector(0.022, 0.086),
      symbol: index < symbolGlyphs.length
        ? symbolGlyphs[index]
        : symbolGlyphs[Math.floor(random() * symbolGlyphs.length)],
      tilt: (random() - 0.5) * 0.9,
    }));

    let width = 0;
    let height = 0;
    let pixelRatio = 1;
    let frameId = 0;
    let hasDrawn = false;
    let planetBounds = button.getBoundingClientRect();
    let prepareTimer: number | undefined;
    let initialResizeDone = false;

    const updateBounds = () => {
      planetBounds = button.getBoundingClientRect();
    };

    const DOT_BASE_RADIUS = 8;
    const dotSpriteCache = new Map<string, { canvas: HTMLCanvasElement; size: number }>();

    const createTrailSprite = (
      length: number,
      thickness: number,
      color: string,
    ): TrailSprite | undefined => {
      const shadowBlur = Math.max(3, thickness * 3);
      const padding = Math.ceil(shadowBlur * 1.5) + 2;
      const cssWidth = length + padding * 2;
      const cssHeight = thickness + padding * 2;
      const sprite = document.createElement('canvas');
      sprite.width = Math.ceil(cssWidth * pixelRatio);
      sprite.height = Math.ceil(cssHeight * pixelRatio);
      const spriteContext = sprite.getContext('2d');
      if (!spriteContext) return undefined;
      spriteContext.scale(pixelRatio, pixelRatio);
      const headX = padding + length;
      const centerY = padding + thickness / 2;
      const gradient = spriteContext.createLinearGradient(padding, centerY, headX, centerY);
      gradient.addColorStop(0, 'rgba(255, 255, 255, 0)');
      gradient.addColorStop(0.7, color);
      gradient.addColorStop(1, '#fff3d4');
      spriteContext.strokeStyle = gradient;
      spriteContext.lineWidth = thickness;
      spriteContext.shadowColor = color;
      spriteContext.shadowBlur = shadowBlur;
      spriteContext.beginPath();
      spriteContext.moveTo(padding, centerY);
      spriteContext.lineTo(headX, centerY);
      spriteContext.stroke();
      return { canvas: sprite, width: cssWidth, height: cssHeight, headX, centerY };
    };

    const prepareSprites = () => {
      const minDimension = Math.min(width, height);
      const scale = Math.max(1, pixelRatio);
      dotSpriteCache.clear();
      particles.forEach((particle) => {
        const bright = particle.depth > 0.35;
        const key = `${particle.color}:${bright ? 'bright' : 'soft'}`;
        let cached = dotSpriteCache.get(key);
        if (!cached) {
          const shadowBlur = DOT_BASE_RADIUS * 5;
          const padding = Math.ceil(shadowBlur * 1.6) + 4;
          const spriteSize = Math.ceil((DOT_BASE_RADIUS + padding) * 2);
          const sprite = document.createElement('canvas');
          sprite.width = Math.ceil(spriteSize * scale);
          sprite.height = Math.ceil(spriteSize * scale);
          const spriteContext = sprite.getContext('2d');
          if (spriteContext) {
            spriteContext.scale(scale, scale);
            spriteContext.fillStyle = bright ? '#fff1cb' : particle.color;
            spriteContext.shadowColor = particle.color;
            spriteContext.shadowBlur = shadowBlur;
            spriteContext.beginPath();
            spriteContext.arc(spriteSize / 2, spriteSize / 2, DOT_BASE_RADIUS, 0, Math.PI * 2);
            spriteContext.fill();
            cached = { canvas: sprite, size: spriteSize };
            dotSpriteCache.set(key, cached);
          }
        }
        if (cached) {
          particle.dotSprite = cached.canvas;
          particle.dotSpriteSize = cached.size;
        }
        const particleSize = minDimension * particle.size * (1 + particle.depth * 0.4);
        particle.trailSprite = createTrailSprite(
          particleSize * (5 + particle.speed * 6),
          Math.max(0.8, particleSize * 0.68),
          particle.color,
        );
        particle.trailAngle = Math.atan2(particle.directionY, particle.directionX);
      });
      symbols.forEach((symbol) => {
        const fontSize = Math.max(16, minDimension * symbol.size * (1 + symbol.depth * 0.4));
        const shadowBlur = Math.max(10, fontSize * 0.62);
        const padding = Math.ceil(shadowBlur * 1.6) + 4;
        const spriteSize = Math.ceil(fontSize * 1.7 + padding * 2);
        const sprite = document.createElement('canvas');
        sprite.width = Math.ceil(spriteSize * scale);
        sprite.height = Math.ceil(spriteSize * scale);
        const spriteContext = sprite.getContext('2d');
        if (!spriteContext) return;
        spriteContext.scale(scale, scale);
        spriteContext.font = `700 ${fontSize}px "Cambria Math", "STIX Two Math", "Times New Roman", Georgia, serif`;
        spriteContext.textAlign = 'center';
        spriteContext.textBaseline = 'middle';
        spriteContext.lineJoin = 'round';
        spriteContext.shadowColor = symbol.color;
        spriteContext.shadowBlur = shadowBlur;
        const shimmer = spriteContext.createLinearGradient(
          spriteSize / 2 - fontSize * 0.55,
          spriteSize / 2 - fontSize * 0.55,
          spriteSize / 2 + fontSize * 0.55,
          spriteSize / 2 + fontSize * 0.55,
        );
        shimmer.addColorStop(0, '#fff6df');
        shimmer.addColorStop(0.34, symbol.color);
        shimmer.addColorStop(1, '#b9a4ff');
        spriteContext.fillStyle = shimmer;
        spriteContext.strokeStyle = 'rgba(255, 243, 220, 0.85)';
        spriteContext.lineWidth = Math.max(0.6, fontSize * 0.022);
        spriteContext.fillText(symbol.symbol, spriteSize / 2, spriteSize / 2);
        spriteContext.shadowBlur = 0;
        spriteContext.strokeText(symbol.symbol, spriteSize / 2, spriteSize / 2);
        symbol.sprite = sprite;
        symbol.spriteSize = spriteSize;
        symbol.trailSprite = createTrailSprite(
          fontSize * 1.05,
          Math.max(1, fontSize * 0.045),
          symbol.color,
        );
        symbol.trailAngle = Math.atan2(symbol.directionY, symbol.directionX);
      });
    };

    const resize = () => {
      const previousWidth = width;
      const previousHeight = height;
      const previousPixelRatio = pixelRatio;
      width = canvas.clientWidth || window.innerWidth;
      height = canvas.clientHeight || window.innerHeight;
      pixelRatio = Math.min(window.devicePixelRatio || 1, 1.5);
      canvas.width = Math.round(width * pixelRatio);
      canvas.height = Math.round(height * pixelRatio);
      context.setTransform(pixelRatio, 0, 0, pixelRatio, 0, 0);
      updateBounds();
      if (!initialResizeDone) {
        initialResizeDone = true;
        prepareSprites();
        return;
      }
      if (width === previousWidth && height === previousHeight && pixelRatio === previousPixelRatio) {
        return;
      }
      if (prepareTimer !== undefined) window.clearTimeout(prepareTimer);
      prepareTimer = window.setTimeout(() => {
        prepareTimer = undefined;
        if (explosionStartRef.current === null) prepareSprites();
      }, 180);
    };

    const clamp01 = (value: number) => Math.max(0, Math.min(1, value));
    const smoothstep = (edge0: number, edge1: number, value: number) => {
      const amount = clamp01((value - edge0) / (edge1 - edge0));
      return amount * amount * (3 - 2 * amount);
    };

    const drawTrail = (
      x: number,
      y: number,
      directionX: number,
      directionY: number,
      length: number,
      color: string,
      alpha: number,
      thickness: number,
    ) => {
      const tailX = x - directionX * length;
      const tailY = y - directionY * length;
      const gradient = context.createLinearGradient(tailX, tailY, x, y);
      gradient.addColorStop(0, 'rgba(255, 255, 255, 0)');
      gradient.addColorStop(0.7, color);
      gradient.addColorStop(1, '#fff3d4');
      context.globalAlpha = alpha;
      context.strokeStyle = gradient;
      context.lineWidth = thickness;
      context.shadowColor = color;
      context.shadowBlur = Math.max(3, thickness * 3);
      context.beginPath();
      context.moveTo(tailX, tailY);
      context.lineTo(x, y);
      context.stroke();
    };

    const drawTrailSprite = (
      spec: BurstVector,
      x: number,
      y: number,
      alpha: number,
      fallbackLength: number,
      fallbackThickness: number,
    ) => {
      const sprite = spec.trailSprite;
      if (!sprite) {
        drawTrail(
          x,
          y,
          spec.directionX,
          spec.directionY,
          fallbackLength,
          spec.color,
          alpha,
          fallbackThickness,
        );
        return;
      }
      context.save();
      context.translate(x, y);
      context.rotate(spec.trailAngle ?? Math.atan2(spec.directionY, spec.directionX));
      context.globalAlpha = alpha;
      context.shadowBlur = 0;
      context.drawImage(
        sprite.canvas,
        -sprite.headX,
        -sprite.centerY,
        sprite.width,
        sprite.height,
      );
      context.restore();
    };

    const renderFrame = (time: number) => {
      frameId = 0;
      const startedAt = explosionStartRef.current;
      if (startedAt === null) {
        if (hasDrawn) {
          context.clearRect(0, 0, width, height);
          hasDrawn = false;
        }
        return;
      }

      const elapsed = Math.max(0, (time - startedAt) / 1000);
      const progress = clamp01(elapsed / duration);
      const fade = 1 - smoothstep(0.76, 1, progress);
      const bounds = planetBounds;
      const centerX = bounds.left + bounds.width / 2;
      const centerY = bounds.top + bounds.height / 2;
      const minDimension = Math.min(width, height);
      const diagonal = Math.hypot(width, height);
      const shieldX = Math.max(1, bounds.width * 0.34);
      const shieldY = Math.max(1, bounds.height * 0.45);
      const shieldCenterY = centerY - bounds.height * 0.07;
      const outsidePlanet = (x: number, y: number) => {
        const planetX = (x - centerX) / shieldX;
        const planetY = (y - shieldCenterY) / shieldY;
        return planetX * planetX + planetY * planetY >= 1;
      };

      context.clearRect(0, 0, width, height);
      context.save();
      context.beginPath();
      context.rect(0, 0, width, height);
      context.ellipse(centerX, shieldCenterY, shieldX, shieldY, 0, 0, Math.PI * 2);
      context.clip('evenodd');

      const motion = { localProgress: 0, depthScale: 1, x: 0, y: 0 };
      const drawMotion = (spec: BurstVector) => {
        const localProgress = clamp01((progress - spec.delay) / (1 - spec.delay));
        const eased = 1 - (1 - localProgress) ** 3;
        const depthScale = 1 + spec.depth * 0.4;
        const distance = diagonal * (0.25 + spec.speed * 0.44) * eased * depthScale;
        const curve = Math.sin(eased * Math.PI) * spec.curve * minDimension;
        const gravity = spec.depth * minDimension * 0.05 * eased * eased;
        motion.localProgress = localProgress;
        motion.depthScale = depthScale;
        motion.x = centerX + spec.directionX * distance - spec.directionY * curve;
        motion.y = centerY + spec.directionY * distance + spec.directionX * curve + gravity;
        return motion;
      };

      particles.forEach((particle) => {
        const motion = drawMotion(particle);
        const alpha = smoothstep(0.02, 0.18, motion.localProgress)
          * (1 - smoothstep(0.72, 1, motion.localProgress))
          * fade
          * (0.55 + (particle.depth + 1) * 0.22);
        if (alpha <= 0.01 || !outsidePlanet(motion.x, motion.y)) return;
        const size = minDimension * particle.size * motion.depthScale;
        drawTrailSprite(
          particle,
          motion.x,
          motion.y,
          alpha * 0.82,
          size * (5 + particle.speed * 6),
          Math.max(0.8, size * 0.68),
        );
        context.globalAlpha = alpha;
        context.shadowBlur = 0;
        if (particle.dotSprite && particle.dotSpriteSize) {
          const dotScale = Math.max(1, size) / DOT_BASE_RADIUS;
          const dotSize = particle.dotSpriteSize * dotScale;
          context.drawImage(
            particle.dotSprite,
            motion.x - dotSize / 2,
            motion.y - dotSize / 2,
            dotSize,
            dotSize,
          );
        } else {
          context.fillStyle = particle.depth > 0.35 ? '#fff1cb' : particle.color;
          context.shadowColor = particle.color;
          context.shadowBlur = size * 5;
          context.beginPath();
          context.arc(motion.x, motion.y, Math.max(1, size), 0, Math.PI * 2);
          context.fill();
        }
      });

      symbols.forEach((symbol) => {
        const motion = drawMotion(symbol);
        const twinkle = 0.82 + Math.sin(elapsed * 2.6 + symbol.rotation) * 0.18;
        const alpha = smoothstep(0.06, 0.23, motion.localProgress)
          * (1 - smoothstep(0.68, 1, motion.localProgress))
          * fade
          * twinkle;
        if (alpha <= 0.01 || !outsidePlanet(motion.x, motion.y)) return;
        const fontSize = Math.max(16, minDimension * symbol.size * motion.depthScale);
        drawTrailSprite(
          symbol,
          motion.x,
          motion.y,
          alpha * 0.66,
          fontSize * 1.05,
          Math.max(1, fontSize * 0.045),
        );
        context.save();
        context.translate(motion.x, motion.y);
        context.rotate(symbol.rotation + elapsed * symbol.spin + symbol.tilt);
        context.globalAlpha = alpha;
        context.shadowBlur = 0;
        if (symbol.sprite && symbol.spriteSize) {
          context.drawImage(
            symbol.sprite,
            -symbol.spriteSize / 2,
            -symbol.spriteSize / 2,
            symbol.spriteSize,
            symbol.spriteSize,
          );
        } else {
          context.font = `700 ${fontSize}px "Cambria Math", "STIX Two Math", "Times New Roman", Georgia, serif`;
          context.textAlign = 'center';
          context.textBaseline = 'middle';
          context.fillStyle = symbol.color;
          context.fillText(symbol.symbol, 0, 0);
        }
        context.restore();
      });
      context.restore();
      context.globalAlpha = 1;
      context.shadowBlur = 0;
      hasDrawn = true;

      if (progress < 1 && !document.hidden) {
        frameId = window.requestAnimationFrame(renderFrame);
      } else {
        context.clearRect(0, 0, width, height);
        hasDrawn = false;
      }
    };

    const startRendering = () => {
      if (!document.hidden && frameId === 0 && explosionStartRef.current !== null) {
        frameId = window.requestAnimationFrame(renderFrame);
      }
    };
    const handleVisibilityChange = () => {
      if (document.hidden && frameId) {
        window.cancelAnimationFrame(frameId);
        frameId = 0;
        if (hasDrawn) {
          context.clearRect(0, 0, width, height);
          hasDrawn = false;
        }
      } else {
        startRendering();
      }
    };

    resize();
    startExplosionLayerRef.current = startRendering;
    window.addEventListener('resize', resize);
    window.addEventListener('scroll', updateBounds, { passive: true });
    window.visualViewport?.addEventListener('resize', resize);
    window.visualViewport?.addEventListener('scroll', updateBounds);
    document.addEventListener('visibilitychange', handleVisibilityChange);
    startRendering();

    return () => {
      window.removeEventListener('resize', resize);
      window.removeEventListener('scroll', updateBounds);
      window.visualViewport?.removeEventListener('resize', resize);
      window.visualViewport?.removeEventListener('scroll', updateBounds);
      document.removeEventListener('visibilitychange', handleVisibilityChange);
      if (prepareTimer !== undefined) window.clearTimeout(prepareTimer);
      if (frameId) window.cancelAnimationFrame(frameId);
      context.clearRect(0, 0, width, height);
      if (startExplosionLayerRef.current === startRendering) {
        startExplosionLayerRef.current = null;
      }
    };
  }, [isSuperOver, stageNumber]);

  useEffect(() => {
    const canvas = canvasRef.current;
    const button = buttonRef.current;
    if (!canvas || !button) return undefined;

    let renderer: THREE.WebGLRenderer;
    try {
      renderer = new THREE.WebGLRenderer({
        canvas,
        alpha: true,
        antialias: true,
        powerPreference: 'low-power',
      });
    } catch (error) {
      console.warn('3D planet rendering is unavailable; showing the visual fallback.', error);
      setWebglFailed(true);
      return undefined;
    }

    const scene = new THREE.Scene();
    const camera = new THREE.PerspectiveCamera(34, 1, 0.1, 100);
    camera.position.set(0, 0.12, 7.6);
    renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 1.25));
    renderer.outputColorSpace = THREE.SRGBColorSpace;
    renderer.toneMapping = THREE.ACESFilmicToneMapping;
    renderer.toneMappingExposure = 1.2;
    renderer.setClearColor(0x000000, 0);

    const progression = THREE.MathUtils.clamp(stageNumber ?? 1, 1, 4);
    scene.add(new THREE.AmbientLight('#c6b5ff', 1.45));
    const keyLight = new THREE.DirectionalLight('#fff0ff', 3.2);
    keyLight.position.set(-3.5, 4.5, 5);
    scene.add(keyLight);
    const rimLight = new THREE.PointLight(isSuperOver ? '#ec31cf' : '#8424fc', 18 + progression * 2, 9);
    rimLight.position.set(3.1, 0.6, -1.5);
    scene.add(rimLight);

    const planetTexture = createPlanetTexture(3921 + progression * 37);
    const planetRoot = new THREE.Group();
    scene.add(planetRoot);

    const coreSurfaceTexture = createCoreSurfaceTexture();
    const coreGlowTexture = createCoreGlowTexture();
    const corePalette = {
      base: new THREE.Color('#5424e4'),
      deepViolet: new THREE.Color('#3c249c'),
      violet: new THREE.Color('#8424fc'),
      magenta: new THREE.Color('#ec31cf'),
      orange: new THREE.Color('#fa9032'),
      gold: new THREE.Color('#ffd08a'),
      lavender: new THREE.Color('#b9a4ff'),
    };
    const coreMaterial = new THREE.MeshPhysicalMaterial({
      color: '#5424e4',
      map: coreSurfaceTexture,
      emissive: '#8424fc',
      emissiveMap: coreSurfaceTexture,
      emissiveIntensity: 1.35,
      roughness: 0.16,
      metalness: 0.38,
      clearcoat: 1,
      clearcoatRoughness: 0.08,
      reflectivity: 1,
    });
    const core = new THREE.Mesh(new THREE.SphereGeometry(1.1, 48, 36), coreMaterial);
    planetRoot.add(core);

    const coreGlow = new THREE.Sprite(new THREE.SpriteMaterial({
      map: coreGlowTexture,
      color: '#ffffff',
      transparent: true,
      depthWrite: false,
      opacity: 0,
      blending: THREE.AdditiveBlending,
    }));
    coreGlow.scale.set(3.6, 3.6, 1);
    planetRoot.add(coreGlow);

    const coreLight = new THREE.PointLight('#fa9032', 0, 12, 2);
    coreLight.position.set(0, 0, 1.1);
    planetRoot.add(coreLight);

    const coreRingMaterial = new THREE.MeshBasicMaterial({
      color: '#fa9032',
      transparent: true,
      opacity: 0,
      depthWrite: false,
      blending: THREE.AdditiveBlending,
    });
    const coreRing = new THREE.Mesh(new THREE.TorusGeometry(1.28, 0.018, 8, 128), coreRingMaterial);
    coreRing.rotation.set(1.18, 0.3, 0.2);
    planetRoot.add(coreRing);
    const coreRingMaterialTwo = new THREE.MeshBasicMaterial({
      color: '#b9a4ff',
      transparent: true,
      opacity: 0,
      depthWrite: false,
      blending: THREE.AdditiveBlending,
    });
    const coreRingTwo = new THREE.Mesh(new THREE.TorusGeometry(1.46, 0.01, 6, 128), coreRingMaterialTwo);
    coreRingTwo.rotation.set(0.4, 1.2, -0.3);
    planetRoot.add(coreRingTwo);

    const coreSparkCount = 48;
    const coreSparkPositions = new Float32Array(coreSparkCount * 3);
    let coreSparkSeed = 4471;
    const nextCoreSpark = () => {
      coreSparkSeed = (coreSparkSeed * 16807) % 2147483647;
      return (coreSparkSeed - 1) / 2147483646;
    };
    for (let index = 0; index < coreSparkCount; index += 1) {
      const radius = 1.18 + nextCoreSpark() * 0.52;
      const theta = nextCoreSpark() * Math.PI * 2;
      const phi = Math.acos(2 * nextCoreSpark() - 1);
      coreSparkPositions[index * 3] = Math.sin(phi) * Math.cos(theta) * radius;
      coreSparkPositions[index * 3 + 1] = Math.cos(phi) * radius;
      coreSparkPositions[index * 3 + 2] = Math.sin(phi) * Math.sin(theta) * radius;
    }
    const coreSparkGeometry = new THREE.BufferGeometry();
    coreSparkGeometry.setAttribute('position', new THREE.BufferAttribute(coreSparkPositions, 3));
    const coreSparkMaterial = new THREE.PointsMaterial({
      color: '#ffd08a',
      size: 0.045,
      transparent: true,
      opacity: 0,
      depthWrite: false,
      blending: THREE.AdditiveBlending,
    });
    const coreSparks = new THREE.Points(coreSparkGeometry, coreSparkMaterial);
    planetRoot.add(coreSparks);

    const surfaceMaterial = new THREE.MeshStandardMaterial({
      map: planetTexture,
      color: '#ded3ff',
      roughness: 0.78,
      metalness: 0.08,
      transparent: true,
      depthWrite: false,
    });
    const underShell = new THREE.Mesh(new THREE.SphereGeometry(1.455, 56, 44), surfaceMaterial);
    planetRoot.add(underShell);

    const icosahedron = new THREE.IcosahedronGeometry(1.46, 0).toNonIndexed();
    const positionAttribute = icosahedron.getAttribute('position');
    const fragments: Fragment[] = [];
    const fragmentMaterialMain = new THREE.MeshStandardMaterial({
      map: planetTexture,
      color: '#ded3ff',
      roughness: 0.7,
      metalness: 0.1,
      side: THREE.DoubleSide,
    });
    const fragmentMaterialAccent = new THREE.MeshStandardMaterial({
      map: planetTexture,
      color: '#e5c4ff',
      roughness: 0.7,
      metalness: 0.1,
      side: THREE.DoubleSide,
    });
    for (let face = 0; face < positionAttribute.count / 3; face += 1) {
      const vertices: [THREE.Vector3, THREE.Vector3, THREE.Vector3] = [
        new THREE.Vector3().fromBufferAttribute(positionAttribute, face * 3),
        new THREE.Vector3().fromBufferAttribute(positionAttribute, face * 3 + 1),
        new THREE.Vector3().fromBufferAttribute(positionAttribute, face * 3 + 2),
      ];
      const { geometry, center } = createFragmentGeometry(vertices, 1.475, 4);
      const mesh = new THREE.Mesh(
        geometry,
        face % 4 === 0 ? fragmentMaterialAccent : fragmentMaterialMain,
      );
      mesh.position.copy(center);
      planetRoot.add(mesh);
      fragments.push({
        mesh,
        origin: center.clone(),
        direction: center.clone().normalize(),
        rotation: mesh.rotation.clone(),
      });
    }
    icosahedron.dispose();

    const cracks = createCracks();
    planetRoot.add(cracks);

    const astronaut = createAstronaut();
    planetRoot.add(astronaut);

    const glowCanvas = document.createElement('canvas');
    glowCanvas.width = 128;
    glowCanvas.height = 128;
    const glowContext = glowCanvas.getContext('2d');
    if (!glowContext) {
      renderer.dispose();
      throw new Error('Canvas 2D context is unavailable for the planet glow.');
    }
    const glowGradient = glowContext.createRadialGradient(64, 64, 4, 64, 64, 64);
    glowGradient.addColorStop(0, 'rgba(132, 36, 252, .46)');
    glowGradient.addColorStop(1, 'rgba(132, 36, 252, 0)');
    glowContext.fillStyle = glowGradient;
    glowContext.fillRect(0, 0, 128, 128);
    const glowTexture = new THREE.CanvasTexture(glowCanvas);
    const glow = new THREE.Sprite(new THREE.SpriteMaterial({
      map: glowTexture,
      color: isSuperOver ? '#ec31cf' : '#8424fc',
      transparent: true,
      depthWrite: false,
      opacity: 0.75,
    }));
    glow.scale.set(5.1, 5.1, 1);
    glow.position.set(0, -0.05, -1.35);
    scene.add(glow);

    const orbitGroup = new THREE.Group();
    scene.add(orbitGroup);
    const orbitMaterial = new THREE.MeshBasicMaterial({
      color: isSuperOver ? '#ec31cf' : '#9c24cc',
      transparent: true,
      opacity: 0.36 + progression * 0.06,
    });
    const orbit = new THREE.Mesh(new THREE.TorusGeometry(2.04, 0.012, 8, 160), orbitMaterial);
    orbit.rotation.set(1.1, -0.18, 0.36);
    orbitGroup.add(orbit);
    const outerOrbit = new THREE.Mesh(
      new THREE.TorusGeometry(2.34, 0.006, 6, 160),
      new THREE.MeshBasicMaterial({ color: '#6c3cfc', transparent: true, opacity: 0.22 }),
    );
    outerOrbit.rotation.set(1.22, 0.42, -0.22);
    orbitGroup.add(outerOrbit);

    const orbiters: Array<{ group: THREE.Group; speed: number }> = [];
    const orbiterCount = 2 + progression;
    for (let index = 0; index < orbiterCount; index += 1) {
      const orbitingBody = new THREE.Group();
      const angle = (index / orbiterCount) * Math.PI * 2;
      const radius = 2.45 + index * 0.16;
      orbitingBody.position.set(Math.cos(angle) * radius, Math.sin(angle) * 0.8, Math.sin(angle) * radius * 0.28);
      const rock = new THREE.Mesh(
        new THREE.IcosahedronGeometry(0.11 + (index % 2) * 0.045, 1),
        new THREE.MeshStandardMaterial({
          color: index === 1 ? '#b9a4ff' : '#6c3cfc',
          roughness: 0.84,
          metalness: 0.12,
        }),
      );
      rock.scale.set(1, 0.78, 1.2);
      orbitingBody.add(rock);
      orbitGroup.add(orbitingBody);
      orbiters.push({ group: orbitingBody, speed: index % 2 === 0 ? 0.11 : -0.075 });
    }

    const starCount = 300 + progression * 30;
    const starPositions = new Float32Array(starCount * 3);
    let starSeed = 1284;
    const nextStarValue = () => {
      starSeed = (starSeed * 16807) % 2147483647;
      return (starSeed - 1) / 2147483646;
    };
    for (let index = 0; index < starCount; index += 1) {
      starPositions[index * 3] = (nextStarValue() - 0.5) * 11;
      starPositions[index * 3 + 1] = (nextStarValue() - 0.5) * 7;
      starPositions[index * 3 + 2] = -2.5 - nextStarValue() * 4;
    }
    const starGeometry = new THREE.BufferGeometry();
    starGeometry.setAttribute('position', new THREE.BufferAttribute(starPositions, 3));
    const stars = new THREE.Points(
      starGeometry,
      new THREE.PointsMaterial({ color: '#e8dfff', size: 0.022, transparent: true, opacity: 0.8 }),
    );
    scene.add(stars);

    const crackViolet = new THREE.Color('#b9a4ff');
    const energyCoral = new THREE.Color('#fa9032');
    const energyPink = new THREE.Color('#ec31cf');

    const mediaQuery = window.matchMedia('(prefers-reduced-motion: reduce)');
    let visible = true;
    let frameId = 0;
    let previousTime = 0;
    let viewWidth = 0;
    let viewHeight = 0;
    const explosionDuration = mediaQuery.matches ? 1.65 : 3.8;
    const updateFraming = () => {
      const bounds = button.getBoundingClientRect();
      if (bounds.width <= 0 || bounds.height <= 0) return;
      const viewportWidth = viewWidth || window.innerWidth;
      const viewportHeight = viewHeight || window.innerHeight;
      const baseZ = bounds.width < 440 ? 8.2 : 7.6;
      const scale = viewportHeight / Math.max(1, bounds.height);
      const z = baseZ * scale;
      camera.aspect = viewportWidth / viewportHeight;
      camera.position.z = z;
      const focal = (viewportHeight / 2) / Math.tan(THREE.MathUtils.degToRad(camera.fov) / 2);
      const centerX = bounds.left + bounds.width / 2;
      const centerY = bounds.top + bounds.height / 2;
      camera.position.x = (viewportWidth / 2 - centerX) * z / focal;
      camera.position.y = (centerY - viewportHeight / 2) * z / focal + 0.12 * (z / baseZ);
      camera.updateProjectionMatrix();
    };
    const resize = () => {
      viewWidth = canvas.clientWidth || window.innerWidth;
      viewHeight = canvas.clientHeight || window.innerHeight;
      renderer.setSize(viewWidth, viewHeight, false);
      updateFraming();
    };

    const renderFrame = (time: number) => {
      frameId = 0;
      const delta = previousTime ? Math.min((time - previousTime) / 1000, 0.05) : 0;
      previousTime = time;

      if (!mediaQuery.matches && !pointerRef.current.active) {
        rotationRef.current.y += delta * (isSuperOver ? 0.2 : 0.14);
      }
      planetRoot.rotation.set(rotationRef.current.x, rotationRef.current.y, 0);
      const start = explosionStartRef.current;
      const elapsed = start === null ? 0 : (time - start) / 1000;
      const reaction = start === null
        ? 0
        : Math.sin(Math.PI * THREE.MathUtils.clamp(elapsed / explosionDuration, 0, 1));
      astronaut.position.y = 1.395
        + (mediaQuery.matches ? 0 : Math.sin(time * 0.0011) * 0.035)
        + reaction * 0.11;
      astronaut.rotation.set(
        -reaction * 0.07,
        mediaQuery.matches ? 0 : Math.sin(time * 0.0007) * 0.1,
        reaction * 0.035,
      );
      orbitGroup.rotation.z += delta * 0.035;
      stars.rotation.z += delta * 0.001;
      orbiters.forEach(({ group, speed }) => {
        group.position.applyAxisAngle(new THREE.Vector3(0, 1, 0), speed * delta);
        group.rotation.x += delta * 0.08;
        group.rotation.y += delta * 0.12;
      });

      if (start !== null) {
        const outward = THREE.MathUtils.smoothstep(elapsed, explosionDuration * 0.06, explosionDuration * 0.36);
        const returnProgress = THREE.MathUtils.smoothstep(elapsed, explosionDuration * 0.58, explosionDuration);
        const spread = Math.max(0, outward - returnProgress);
        fragments.forEach((fragment, index) => {
          fragment.mesh.position.copy(fragment.origin)
            .addScaledVector(fragment.direction, spread * (1.45 + (index % 4) * 0.14));
          const twist = spread * ((index % 2 === 0 ? 1 : -1) * 0.48);
          fragment.mesh.rotation.set(
            fragment.rotation.x + twist,
            fragment.rotation.y + twist * 0.72,
            fragment.rotation.z - twist * 0.5,
          );
        });
        const surfaceFade = THREE.MathUtils.smoothstep(elapsed, explosionDuration * 0.13, explosionDuration * 0.4);
        surfaceMaterial.opacity = 1 - surfaceFade * 0.95;
        const crackFade = THREE.MathUtils.smoothstep(elapsed, explosionDuration * 0.08, explosionDuration * 0.24)
          * (1 - THREE.MathUtils.smoothstep(elapsed, explosionDuration * 0.58, explosionDuration));
        const crackMaterial = cracks.userData.material as THREE.LineBasicMaterial;
        crackMaterial.opacity = crackFade;
        crackMaterial.color.copy(crackViolet)
          .lerp(energyCoral, THREE.MathUtils.smoothstep(elapsed, explosionDuration * 0.08, explosionDuration * 0.32))
          .lerp(energyPink, THREE.MathUtils.smoothstep(elapsed, explosionDuration * 0.22, explosionDuration * 0.48) * 0.45);
        const pulse = mediaQuery.matches ? 0.5 : 0.5 + 0.5 * Math.sin(time * 0.006);
        coreMaterial.emissiveIntensity = 1.35 + surfaceFade * (5.2 + pulse * 1.6);
        coreMaterial.emissive.copy(corePalette.violet)
          .lerp(corePalette.orange, surfaceFade * 0.62)
          .lerp(corePalette.magenta, surfaceFade * 0.3);
        coreMaterial.color.copy(corePalette.deepViolet)
          .lerp(corePalette.magenta, surfaceFade * 0.42)
          .lerp(corePalette.orange, surfaceFade * 0.18);
        coreGlow.material.opacity = surfaceFade * 0.92;
        const glowScale = 3.4 + surfaceFade * (2.3 + pulse * 0.5);
        coreGlow.scale.set(glowScale, glowScale, 1);
        coreLight.intensity = surfaceFade * (20 + pulse * 9);
        coreLight.color.copy(corePalette.orange).lerp(corePalette.violet, 0.32 + pulse * 0.28);
        coreRingMaterial.opacity = surfaceFade * 0.7;
        coreRingMaterialTwo.opacity = surfaceFade * 0.5;
        coreRing.rotation.z += delta * 0.9;
        coreRingTwo.rotation.z -= delta * 0.65;
        coreSparkMaterial.opacity = surfaceFade * 0.9;
        coreSparks.rotation.y += delta * 0.35;
        core.scale.setScalar(1 + surfaceFade * (0.06 + pulse * 0.03));
        planetRoot.position.x = elapsed < 0.42
          ? Math.sin(time * 0.055) * (1 - elapsed / 0.42) * 0.045
          : 0;

        if (elapsed >= explosionDuration) {
          explosionStartRef.current = null;
          surfaceMaterial.opacity = 1;
          coreMaterial.emissiveIntensity = 1.35;
          coreMaterial.emissive.copy(corePalette.violet);
          coreMaterial.color.copy(corePalette.base);
          coreGlow.material.opacity = 0;
          coreLight.intensity = 0;
          coreRingMaterial.opacity = 0;
          coreRingMaterialTwo.opacity = 0;
          coreSparkMaterial.opacity = 0;
          core.scale.setScalar(1);
          planetRoot.position.x = 0;
          crackMaterial.opacity = 0;
        }
      }

      renderer.render(scene, camera);
      if (visible && !document.hidden) frameId = window.requestAnimationFrame(renderFrame);
    };

    const startRendering = () => {
      if (visible && !document.hidden && frameId === 0) {
        frameId = window.requestAnimationFrame(renderFrame);
      }
    };
    const visibilityObserver = typeof IntersectionObserver === 'undefined'
      ? null
      : new IntersectionObserver(([entry]) => {
        visible = entry.isIntersecting;
        if (visible) startRendering();
        else if (frameId) {
          window.cancelAnimationFrame(frameId);
          frameId = 0;
          renderer.clear();
        }
      });
    visibilityObserver?.observe(button);
    const resizeObserver = typeof ResizeObserver === 'undefined'
      ? null
      : new ResizeObserver(updateFraming);
    resizeObserver?.observe(button);

    const onVisibilityChange = () => {
      if (document.hidden && frameId) {
        window.cancelAnimationFrame(frameId);
        frameId = 0;
      } else {
        startRendering();
      }
    };
    document.addEventListener('visibilitychange', onVisibilityChange);
    window.addEventListener('resize', resize);
    window.addEventListener('scroll', updateFraming, { passive: true });
    window.visualViewport?.addEventListener('resize', resize);
    window.visualViewport?.addEventListener('scroll', updateFraming);
    resize();
    startRendering();

    return () => {
      visibilityObserver?.disconnect();
      resizeObserver?.disconnect();
      document.removeEventListener('visibilitychange', onVisibilityChange);
      window.removeEventListener('resize', resize);
      window.removeEventListener('scroll', updateFraming);
      window.visualViewport?.removeEventListener('resize', resize);
      window.visualViewport?.removeEventListener('scroll', updateFraming);
      if (frameId) window.cancelAnimationFrame(frameId);
      renderer.dispose();
      const disposedMaterials = new Set<THREE.Material>();
      const disposeMaterial = (material: THREE.Material) => {
        if (disposedMaterials.has(material)) return;
        disposedMaterials.add(material);
        material.dispose();
      };
      scene.traverse((object) => {
        if (object instanceof THREE.Mesh || object instanceof THREE.Points || object instanceof THREE.Line) {
          object.geometry.dispose();
          const materials = Array.isArray(object.material) ? object.material : [object.material];
          materials.forEach(disposeMaterial);
        } else if (object instanceof THREE.Sprite) {
          disposeMaterial(object.material);
        }
      });
      planetTexture.dispose();
      glowTexture.dispose();
      coreSurfaceTexture.dispose();
      coreGlowTexture.dispose();
    };
  }, [isSuperOver, stageNumber]);

  useEffect(() => () => {
    if (explosionTimeoutRef.current !== undefined) {
      window.clearTimeout(explosionTimeoutRef.current);
    }
  }, []);

  const handlePointerDown = (event: PointerEvent<HTMLButtonElement>) => {
    pointerRef.current = {
      active: true,
      lastX: event.clientX,
      lastY: event.clientY,
      distance: 0,
    };
    draggedRef.current = false;
    event.currentTarget.setPointerCapture(event.pointerId);
  };

  const handlePointerMove = (event: PointerEvent<HTMLButtonElement>) => {
    if (!pointerRef.current.active) return;
    const deltaX = event.clientX - pointerRef.current.lastX;
    const deltaY = event.clientY - pointerRef.current.lastY;
    pointerRef.current.distance += Math.abs(deltaX) + Math.abs(deltaY);
    pointerRef.current.lastX = event.clientX;
    pointerRef.current.lastY = event.clientY;
    rotationRef.current.y += deltaX * 0.008;
    rotationRef.current.x = THREE.MathUtils.clamp(rotationRef.current.x + deltaY * 0.006, -0.75, 0.75);
  };

  const handlePointerUp = (event: PointerEvent<HTMLButtonElement>) => {
    pointerRef.current.active = false;
    if (pointerRef.current.distance > 8) {
      draggedRef.current = true;
      window.setTimeout(() => {
        draggedRef.current = false;
      }, 0);
    }
    if (event.currentTarget.hasPointerCapture(event.pointerId)) {
      event.currentTarget.releasePointerCapture(event.pointerId);
    }
  };

  const handleExplore = () => {
    if (draggedRef.current || explosionActiveRef.current) return;
    explosionActiveRef.current = true;
    setIsExploding(true);
    explosionStartRef.current = performance.now();
    startExplosionLayerRef.current?.();
    const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    const duration = reducedMotion ? 1650 : 3800;
    explosionTimeoutRef.current = window.setTimeout(() => {
      explosionActiveRef.current = false;
      setIsExploding(false);
    }, duration);
  };

  return (
    <>
      <div className={`team-room-planet${isSuperOver ? ' team-room-planet--super-over' : ''}${isExploding ? ' is-exploding' : ''}`}>
        <button
          ref={buttonRef}
          className={`team-room-planet__control${webglFailed ? ' team-room-planet__control--fallback' : ''}`}
          type="button"
          aria-label={isExploding ? 'Planet core revealed, reforming' : 'Explore the rotating planet'}
          aria-disabled={isExploding}
          onPointerDown={handlePointerDown}
          onPointerMove={handlePointerMove}
          onPointerUp={handlePointerUp}
          onPointerCancel={handlePointerUp}
          onClick={handleExplore}
        >
          <div className="team-room-planet-fallback" aria-hidden="true">
            <div className="team-room-planet-fallback__halo" />
            <div className="team-room-planet-fallback__core" />
            <div className="team-room-planet-fallback__orb">
              <span className="team-room-planet-fallback__land team-room-planet-fallback__land--one" />
              <span className="team-room-planet-fallback__land team-room-planet-fallback__land--two" />
              <span className="team-room-planet-fallback__land team-room-planet-fallback__land--three" />
              <span className="team-room-planet-fallback__crack team-room-planet-fallback__crack--one" />
              <span className="team-room-planet-fallback__crack team-room-planet-fallback__crack--two" />
            </div>
            <div className="team-room-planet-fallback__symbols">
              {FALLBACK_MATH_SYMBOLS.map((symbol) => (
                <span key={symbol} className="team-room-planet-fallback__symbol">{symbol}</span>
              ))}
            </div>
            {createFallbackAstronaut()}
          </div>
          <span className="team-room-planet__glow" aria-hidden="true" />
        </button>
        <span className="team-room-planet__orbit team-room-planet__orbit--one" aria-hidden="true" />
        <span className="team-room-planet__orbit team-room-planet__orbit--two" aria-hidden="true" />
        <span className="team-room-planet__moon team-room-planet__moon--one" aria-hidden="true" />
        <span className="team-room-planet__moon team-room-planet__moon--two" aria-hidden="true" />
      </div>
      <canvas
        ref={canvasRef}
        className={`team-room-planet__canvas${webglFailed ? ' team-room-planet__canvas--fallback' : ''}`}
        aria-hidden="true"
      />
      <canvas
        ref={explosionCanvasRef}
        className="team-room-explosion-canvas"
        aria-hidden="true"
      />
    </>
  );
}
