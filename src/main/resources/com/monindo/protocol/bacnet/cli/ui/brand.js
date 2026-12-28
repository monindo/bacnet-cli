// The names and the colours of the page: the only place that has them.

export const brand = {
  vendor: 'Monindo',
  tool: 'bacnet',
  protocol: 'BACnet',
  web: 'https://github.com/monindo/bacnet-cli',
  copyright: 'Copyright (C) 2026 Arnaud Rolly',
  licence: 'AGPL-3.0-only',
  notice: 'BACnet is a registered trademark of ASHRAE. This project is not affiliated with or endorsed by ASHRAE.'
};

export const themes = {
  light: {
    dark: false,
    colors: {
      background: '#F3F4F6', surface: '#FFFFFF', 'surface-light': '#EAECEF', 'surface-bright': '#FFFFFF', 'surface-variant': '#3C4450', 'on-surface-variant': '#FFFFFF',
      primary: '#2B5C94', secondary: '#56606D', success: '#1A7037', warning: '#8A5A00', error: '#B3261E', info: '#2B5C94'
    }
  },
  dark: {
    dark: true,
    colors: {
      background: '#14171B', surface: '#1C2025', 'surface-light': '#2A3037', 'surface-bright': '#D5DAE0', 'surface-variant': '#C3CAD3', 'on-surface-variant': '#14171B',
      primary: '#8DB8E8', secondary: '#A3ADB9', success: '#6CC98A', warning: '#E3B341', error: '#F2938C', info: '#8DB8E8'
    }
  }
};
