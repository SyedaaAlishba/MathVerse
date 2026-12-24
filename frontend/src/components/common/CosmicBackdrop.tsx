import type { CSSProperties } from 'react';

interface SparkleSpec {
  x: string;
  y: string;
  size: string;
  duration: string;
  delay: string;
}

interface ParticleSpec {
  x: string;
  y: string;
  duration: string;
  delay: string;
}

/** Four-point star glints scattered across the deep-space canvas. */
const SPARKLES: SparkleSpec[] = [
  { x: '8%', y: '20%', size: '16px', duration: '5.5s', delay: '0s' },
  { x: '25%', y: '63%', size: '12px', duration: '6.5s', delay: '-1.8s' },
  { x: '46%', y: '13%', size: '14px', duration: '7s', delay: '-3.2s' },
  { x: '62%', y: '74%', size: '12px', duration: '5.8s', delay: '-2.4s' },
  { x: '84%', y: '28%', size: '18px', duration: '6.2s', delay: '-4s' },
  { x: '92%', y: '57%', size: '12px', duration: '7.4s', delay: '-0.9s' },
  { x: '37%', y: '89%', size: '14px', duration: '6.8s', delay: '-5s' },
  { x: '73%', y: '6%', size: '12px', duration: '5.2s', delay: '-2.9s' },
];

/** Slow-drifting cosmic dust motes. */
const PARTICLES: ParticleSpec[] = [
  { x: '12%', y: '70%', duration: '26s', delay: '0s' },
  { x: '22%', y: '44%', duration: '31s', delay: '-6s' },
  { x: '33%', y: '82%', duration: '24s', delay: '-12s' },
  { x: '41%', y: '30%', duration: '29s', delay: '-3s' },
  { x: '52%', y: '66%', duration: '34s', delay: '-17s' },
  { x: '58%', y: '18%', duration: '27s', delay: '-9s' },
  { x: '67%', y: '52%', duration: '32s', delay: '-21s' },
  { x: '76%', y: '84%', duration: '25s', delay: '-4s' },
  { x: '83%', y: '36%', duration: '30s', delay: '-14s' },
  { x: '90%', y: '68%', duration: '28s', delay: '-8s' },
  { x: '6%', y: '38%', duration: '33s', delay: '-19s' },
  { x: '47%', y: '94%', duration: '23s', delay: '-11s' },
];

function withVars(spec: Record<string, string>): CSSProperties {
  return spec as CSSProperties;
}

/**
 * Full-canvas decorative starfield: nebula haze, twinkling star layers,
 * glints, drifting particles, a passing comet and edge planets.
 * Purely presentational and hidden from assistive technology.
 */
export function CosmicBackdrop() {
  return (
    <div className="login-cosmos" aria-hidden="true">
      <span className="login-cosmos__nebula login-cosmos__nebula--violet" />
      <span className="login-cosmos__nebula login-cosmos__nebula--magenta" />
      <span className="login-cosmos__nebula login-cosmos__nebula--ember" />
      <span className="login-cosmos__streak" />

      <span className="login-cosmos__stars login-cosmos__stars--far" />
      <span className="login-cosmos__stars login-cosmos__stars--near" />

      {SPARKLES.map((sparkle) => (
        <span
          key={`sparkle-${sparkle.x}-${sparkle.y}`}
          className="login-cosmos__sparkle"
          style={withVars({
            '--x': sparkle.x,
            '--y': sparkle.y,
            '--size': sparkle.size,
            '--dur': sparkle.duration,
            '--delay': sparkle.delay,
          })}
        />
      ))}

      {PARTICLES.map((particle) => (
        <span
          key={`particle-${particle.x}-${particle.y}`}
          className="login-cosmos__particle"
          style={withVars({
            '--x': particle.x,
            '--y': particle.y,
            '--dur': particle.duration,
            '--delay': particle.delay,
          })}
        />
      ))}

      <span className="login-cosmos__comet" />

      <span className="login-cosmos__planet login-cosmos__planet--horizon" />
      <span className="login-cosmos__planet login-cosmos__planet--moon" />
      <span className="login-cosmos__planet login-cosmos__planet--left" />
      <span className="login-cosmos__planet login-cosmos__planet--top-right" />
      <span className="login-cosmos__planet login-cosmos__planet--bottom-right" />
    </div>
  );
}
