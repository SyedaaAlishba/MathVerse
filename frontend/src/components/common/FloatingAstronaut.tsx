import astronautUrl from '../../assets/images/astronaut-3d.png';

/**
 * Realistic HD 3D astronaut riding a glowing cosmic comet trail.
 * Decorative only: no text, no interactive content, hidden from AT.
 * The whole scene floats via CSS (see `login.css`), and animations
 * are disabled under reduced motion.
 */
export function FloatingAstronaut() {
  return (
    <div className="login-astro" aria-hidden="true">
      <svg
        className="login-astro__trail-svg"
        viewBox="0 0 560 520"
        preserveAspectRatio="xMidYMid meet"
        focusable="false"
      >
        <defs>
          <radialGradient id="mvAstroHalo" cx="50%" cy="50%" r="50%">
            <stop offset="0%" stopColor="#6C3CFC" stopOpacity="0.45" />
            <stop offset="55%" stopColor="#5424E4" stopOpacity="0.16" />
            <stop offset="100%" stopColor="#5424E4" stopOpacity="0" />
          </radialGradient>
          <linearGradient id="mvAstroTrail" x1="0" y1="1" x2="1" y2="0">
            <stop offset="0%" stopColor="#FA9032" />
            <stop offset="42%" stopColor="#EC31CF" />
            <stop offset="100%" stopColor="#6C3CFC" />
          </linearGradient>
          <linearGradient id="mvAstroTrailCore" x1="0" y1="1" x2="1" y2="0">
            <stop offset="0%" stopColor="#F9FAFE" stopOpacity="0.95" />
            <stop offset="34%" stopColor="#FA9032" stopOpacity="0.95" />
            <stop offset="72%" stopColor="#EC31CF" stopOpacity="0.9" />
            <stop offset="100%" stopColor="#B9A4FF" stopOpacity="0.75" />
          </linearGradient>
        </defs>

        <ellipse className="login-astro__halo" cx="272" cy="278" rx="240" ry="240" fill="url(#mvAstroHalo)" />

        <g className="login-astro__trail">
          <path
            className="login-astro__trail-glow"
            fill="url(#mvAstroTrail)"
            d="M -620,300 C -520,304 -360,318 -210,346 C -70,468 120,530 332,452 C 414,398 472,332 536,272 C 478,346 422,410 346,462 C 238,532 34,558 -170,424 C -300,412 -450,392 -580,376 Z"
          />
          <path
            fill="url(#mvAstroTrail)"
            d="M -620,300 C -520,304 -360,318 -210,346 C -70,468 120,530 332,452 C 414,398 472,332 536,272 C 478,346 422,410 346,462 C 238,532 34,558 -170,424 C -300,412 -450,392 -580,376 Z"
          />
          <path
            fill="url(#mvAstroTrailCore)"
            opacity="0.85"
            d="M -610,318 C -510,322 -350,336 -200,368 C -70,478 130,514 330,462 C 408,412 464,348 522,292 C 466,352 416,416 344,470 C 234,538 40,566 -166,434 C -300,424 -450,406 -570,356 Z"
          />
          <path
            className="login-astro__trail-flow"
            fill="none"
            stroke="#F9FAFE"
            strokeWidth="5"
            strokeLinecap="round"
            strokeDasharray="46 300"
            opacity="0.8"
            d="M -40,478 C 60,500 240,516 334,457 C 412,404 468,344 524,286"
          />
        </g>
      </svg>

      <img
        className="login-astro__img"
        src={astronautUrl}
        alt=""
        draggable={false}
      />
    </div>
  );
}
