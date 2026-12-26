import '../lib/engine.dart';

void main() {
  for (final s in [0.0, .5, 1.0]) {
    for (final h in [0.0, .5, 1.0]) {
      for (final e in [-1.0, 0.0, 1.0]) {
        final c = curve(s, h, e);
        assert(c.first == 0 && c.last <= 65535);
        for (int i = 1; i < c.length; i++) {
          assert(c[i] >= c[i - 1]);
        }
      }
    }
  }
  assert(Profile.choose(3000, 900, 8, 128, 2000).megapixels == 16);
  assert(Profile.choose(15000, 6200, 8, 512, 3100).megapixels == 64);
  assert(Profile.choose(15000, 250, 8, 512, 3100).megapixels <= 7);
  assert(curve(.9, .4, 0)[400] > curve(0, .4, 0)[400]);
  print('Tone and budget checks passed');
}
