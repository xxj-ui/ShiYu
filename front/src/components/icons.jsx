/** 细线图标：统一 18px、继承 currentColor；调用方可用 className 覆盖尺寸 */

const BASE = {
  viewBox: '0 0 24 24',
  className: 'icon',
  'aria-hidden': true,
};

const STROKE = {
  fill: 'none',
  stroke: 'currentColor',
  strokeWidth: 1.7,
  strokeLinecap: 'round',
  strokeLinejoin: 'round',
};

export function MoonIcon(props) {
  return (
    <svg {...BASE} {...STROKE} {...props}>
      <path d="M20 14.5A8.5 8.5 0 0 1 9.5 4a7 7 0 1 0 10.5 10.5Z" />
    </svg>
  );
}

export function SunIcon(props) {
  return (
    <svg {...BASE} {...STROKE} {...props}>
      <circle cx="12" cy="12" r="4" />
      <path d="M12 2v2M12 20v2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M2 12h2M20 12h2M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4" />
    </svg>
  );
}

export function PlusIcon(props) {
  return (
    <svg {...BASE} {...STROKE} strokeWidth="1.8" {...props}>
      <path d="M12 5v14M5 12h14" />
    </svg>
  );
}

export function InfoIcon(props) {
  return (
    <svg {...BASE} {...STROKE} {...props}>
      <circle cx="12" cy="12" r="9" />
      <path d="M12 11v5M12 8h.01" />
    </svg>
  );
}

export function TrashIcon(props) {
  return (
    <svg {...BASE} {...STROKE} {...props}>
      <path d="M4 7h16M9 7V4.5h6V7M6.5 7l.8 12h9.4l.8-12M10 11v5M14 11v5" />
    </svg>
  );
}

export function MenuIcon(props) {
  return (
    <svg {...BASE} {...STROKE} strokeWidth="1.8" {...props}>
      <path d="M4 7h16M4 12h16M4 17h16" />
    </svg>
  );
}

export function DotsIcon(props) {
  return (
    <svg {...BASE} {...props} fill="currentColor">
      <circle cx="5" cy="12" r="1.6" />
      <circle cx="12" cy="12" r="1.6" />
      <circle cx="19" cy="12" r="1.6" />
    </svg>
  );
}

export function SendIcon(props) {
  return (
    <svg {...BASE} {...STROKE} strokeWidth="2" {...props}>
      <path d="M12 19V5M6 11l6-6 6 6" />
    </svg>
  );
}

export function StopIcon(props) {
  return (
    <svg {...BASE} {...props} fill="currentColor">
      <rect x="7" y="7" width="10" height="10" rx="1.5" />
    </svg>
  );
}
