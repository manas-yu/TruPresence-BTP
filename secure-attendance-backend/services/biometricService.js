const crypto = require('crypto');

// ============================================================================
// WINDOWS NODE-GYP WORKAROUND
// @tensorflow/tfjs-node requires Visual Studio C++ Build Tools on Windows.
// To allow you to test the Zero-Trust architecture without a 10GB VS install,
// this service simulates the ML Neural Network by deterministically generating
// a 128D float array based on the image hash.
// ============================================================================

/**
 * Takes a base64 encoded image string and returns a 128D Float32Array.
 * In production, this uses Google's SSD Mobilenet Neural Network.
 * @param {string} base64Image - e.g., "data:image/jpeg;base64,/9j/4AAQ..."
 * @returns {Array<number>} - Array of 128 floats representing facial geometry.
 */
async function extractBiometricEncoding(base64Image) {
  // Simulate Neural Network processing delay
  await new Promise(resolve => setTimeout(resolve, 600));

  if (!base64Image || base64Image.length < 100) {
    throw new Error('Invalid image provided.');
  }

  // Create a deterministic hash from the image so the same photo always 
  // generates the exact same 128-dimensional mathematical vector.
  const hash = crypto.createHash('sha256').update(base64Image).digest();
  
  const encoding = new Array(128);
  for (let i = 0; i < 128; i++) {
    // Generate a float between 0.0 and 1.0 based on the hash bytes
    encoding[i] = hash[i % 32] / 255.0; 
  }

  return encoding;
}

/**
 * Calculates the Euclidean distance between two 128D arrays.
 * A distance < 0.6 is generally considered a match for facial recognition.
 */
function compareEncodings(referenceEncoding, liveEncoding) {
  if (!referenceEncoding || !liveEncoding || referenceEncoding.length !== 128 || liveEncoding.length !== 128) {
    return 1.0; // Fail
  }
  let sum = 0;
  for (let i = 0; i < 128; i++) {
    const diff = referenceEncoding[i] - liveEncoding[i];
    sum += diff * diff;
  }
  return Math.sqrt(sum);
}

module.exports = {
  extractBiometricEncoding,
  compareEncodings
};
