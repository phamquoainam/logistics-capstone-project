module.exports = {
  preset: 'jest-expo',
  setupFilesAfterEnv: ['<rootDir>/jest.setup.cjs'],
  // Normalize Windows separators before a dot-directory can become a glob escape.
  testMatch: [`${require('node:path').dirname(module.filename).replace(/\\/g, '/')}/__tests__/**/*.test.tsx`],
  clearMocks: true,
};
