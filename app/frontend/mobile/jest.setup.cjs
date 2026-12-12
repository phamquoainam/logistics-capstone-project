const { jest: testRuntime } = require('@jest/globals');

testRuntime.mock('react-native-safe-area-context', () => require('react-native-safe-area-context/jest/mock').default);
