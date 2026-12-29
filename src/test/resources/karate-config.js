function fn() {
  var config = {};
  config.baseUrl = karate.properties['demo.baseUrl'] || 'http://127.0.0.1:8080';
  karate.configure('connectTimeout', 5000);
  karate.configure('readTimeout', 5000);
  return config;
}
