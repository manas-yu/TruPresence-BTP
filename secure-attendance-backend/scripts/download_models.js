const fs = require('fs');
const path = require('path');
const https = require('https');

const modelsDir = path.join(__dirname, 'models');
if (!fs.existsSync(modelsDir)) {
  fs.mkdirSync(modelsDir);
}

const baseUrl = 'https://raw.githubusercontent.com/vladmandic/face-api/master/model/';
const files = [
  'ssd_mobilenetv1_model-weights_manifest.json',
  'ssd_mobilenetv1_model-shard1',
  'ssd_mobilenetv1_model-shard2',
  'face_landmark_68_model-weights_manifest.json',
  'face_landmark_68_model-shard1',
  'face_recognition_model-weights_manifest.json',
  'face_recognition_model-shard1',
  'face_recognition_model-shard2'
];

console.log('Downloading ML Face Recognition Models (approx 15MB)...');

let completed = 0;
files.forEach(file => {
  const dest = path.join(modelsDir, file);
  const fileStream = fs.createWriteStream(dest);
  
  https.get(baseUrl + file, (res) => {
    res.pipe(fileStream);
    fileStream.on('finish', () => {
      completed++;
      console.log(`[${completed}/${files.length}] Downloaded ${file}`);
      if (completed === files.length) {
        console.log('\n✅ All ML Models downloaded successfully into /models directory.');
      }
    });
  }).on('error', (err) => {
    console.error(`Error downloading ${file}:`, err.message);
  });
});
