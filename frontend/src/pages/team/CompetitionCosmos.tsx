import type { CSSProperties } from 'react';

interface ParticleSpec {
  x: string;
  y: string;
  duration: string;
  delay: string;
}

/** Slow-drifting intergalactic dust motes. */
const PARTICLES: ParticleSpec[] = [
  { x: '8%', y: '34%', duration: '30s', delay: '0s' },
  { x: '16%', y: '76%', duration: '36s', delay: '-6s' },
  { x: '27%', y: '52%', duration: '26s', delay: '-14s' },
  { x: '38%', y: '88%', duration: '34s', delay: '-3s' },
  { x: '46%', y: '28%', duration: '31s', delay: '-18s' },
  { x: '57%', y: '64%', duration: '28s', delay: '-9s' },
  { x: '66%', y: '18%', duration: '37s', delay: '-22s' },
  { x: '74%', y: '82%', duration: '25s', delay: '-11s' },
  { x: '86%', y: '44%', duration: '33s', delay: '-16s' },
  { x: '93%', y: '70%', duration: '29s', delay: '-5s' },
];

function particleStyle(particle: ParticleSpec): CSSProperties {
  return {
    '--x': particle.x,
    '--y': particle.y,
    '--dur': particle.duration,
    '--delay': particle.delay,
  } as CSSProperties;
}

/**
 * Layered intergalactic environment for the live competition: nebulae,
 * three star fields, meteor trails, asteroids, drifting dust and large
 * partially visible planets with rings. Purely presentational and hidden
 * from assistive technology.
 */
export function CompetitionCosmos() {
  return (
    <div className="competition-cosmos" aria-hidden="true">
      <span className="competition-cosmos__nebula competition-cosmos__nebula--violet" />
      <span className="competition-cosmos__nebula competition-cosmos__nebula--magenta" />
      <span className="competition-cosmos__nebula competition-cosmos__nebula--ember" />
      <span className="competition-cosmos__nebula competition-cosmos__nebula--deep" />
      <span className="competition-cosmos__band" />

      <span className="competition-cosmos__stars competition-cosmos__stars--far" />
      <span className="competition-cosmos__stars competition-cosmos__stars--mid" />
      <span className="competition-cosmos__stars competition-cosmos__stars--near" />

      <span className="competition-cosmos__meteor competition-cosmos__meteor--one" />
      <span className="competition-cosmos__meteor competition-cosmos__meteor--two" />
      <span className="competition-cosmos__meteor competition-cosmos__meteor--three" />

      <span className="competition-cosmos__asteroid competition-cosmos__asteroid--one" />
      <span className="competition-cosmos__asteroid competition-cosmos__asteroid--two" />
      <span className="competition-cosmos__asteroid competition-cosmos__asteroid--three" />
      <span className="competition-cosmos__asteroid competition-cosmos__asteroid--four" />

      {PARTICLES.map((particle) => (
        <span
          key={`particle-${particle.x}-${particle.y}`}
          className="competition-cosmos__particle"
          style={particleStyle(particle)}
        />
      ))}

      <span className="competition-cosmos__planet competition-cosmos__planet--left">
        <span className="competition-cosmos__ring competition-cosmos__ring--one" />
        <span className="competition-cosmos__ring competition-cosmos__ring--two" />
      </span>
      <span className="competition-cosmos__planet competition-cosmos__planet--right">
        <span className="competition-cosmos__ring competition-cosmos__ring--right" />
      </span>
      <span className="competition-cosmos__planet competition-cosmos__planet--top" />
      <span className="competition-cosmos__moon" />
    </div>
  );
}
