/* Geometry for each saved home orb, using the bundled offline THREE runtime. */
window.createHomeOrbGeometry = function (THREE, key) {
  switch (key) {
    case 'cosmic_pulsar': return new THREE.TorusKnotGeometry(1.05, 0.28, 128, 20, 2, 3);
    case 'quantum_core': return new THREE.IcosahedronGeometry(1.6, 2);
    case 'cyber_ring': return new THREE.TorusGeometry(1.25, 0.22, 24, 100);
    case 'siri_glow': {
      var geometry = new THREE.SphereGeometry(1.6, 64, 48);
      geometry.scale(1, 0.58, 1);
      return geometry;
    }
    default: return new THREE.SphereGeometry(1.6, 64, 64);
  }
};
