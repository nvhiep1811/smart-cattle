/** Translucent grass tuft drawn in the corners of the active navigation item. */
export const NavGrass = ({ side }: { side: 'left' | 'right' }) => (
  <svg
    aria-hidden
    width="52"
    height="30"
    viewBox="0 0 52 30"
    fill="#ffffff"
    className={`pointer-events-none absolute -bottom-0.5 opacity-55 transition-opacity duration-200 ${side === 'left' ? 'left-0' : 'right-0 -scale-x-100'}`}
  >
    <g fillOpacity="0.45">
      <path d="M3 30C4.5 21 3.5 14 0.5 8C4.5 13.5 6.5 21 6 30Z" />
      <path d="M13 30C14.5 21 18.5 14 25 9.5C20 15 17 21.5 16 30Z" />
      <path d="M24 30C26 24 30.5 19.5 38 17.5C32.5 21 29 25 27.5 30Z" />
      <path d="M34 30C36 27 40 25 47 24.5C41.5 26.5 38.5 28 37 30Z" />
    </g>
    <path d="M7 30C8 19 7 10 3.5 2.5C9 10 11 19 10 30Z" />
    <path d="M10.5 30C12 22.5 15.5 17 21.5 13C17.5 18 15 23.5 14 30Z" />
    <path d="M17.5 30C18.5 25.5 18 21.5 15.5 18C20.5 21.5 22 25.5 21 30Z" />
    <path d="M28.5 30C31 26.5 35 24.5 41 24C36 26 33.5 28 32 30Z" />
    <path
      d="M5.2 22C5.4 14 7 8.5 10.5 3.5"
      fill="none"
      stroke="#ffffff"
      strokeWidth="0.8"
      strokeLinecap="round"
      strokeOpacity="0.8"
    />
    <ellipse cx="11" cy="3" rx="1.3" ry="2.6" transform="rotate(32 11 3)" fillOpacity="0.9" />
  </svg>
);
