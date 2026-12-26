import 'dart:math';

class Profile {
  final int megapixels;
  const Profile(this.megapixels);
  static Profile choose(int ramMb, int freeMb, int cores, int heapMb, int mhz) {
    final high = ramMb >= 10500 && cores >= 8 && mhz >= 2600 && freeMb >= 2700;
    final mid = ramMb >= 5200 && cores >= 6 && freeMb >= 1300;
    final cap = high
        ? 64
        : mid
        ? 32
        : 16;
    // Leave room for Flutter, preview, encoding and camera buffers.
    final safe = min((heapMb * .50 / 4).floor(), (freeMb * .28 / 10).floor());
    return Profile(max(1, min(cap, safe)));
  }
}

// Linear-light tone curve. The same gain is applied to all three channels.
List<int> curve(double shadows, double highlights, double ev) {
  final exposure = pow(2, ev);
  return List.generate(4096, (i) {
    final x = i / 4095;
    final y = x * exposure * (1 + shadows * pow(1 - x, 3));
    final knee = .95 - .55 * highlights;
    final out = y <= knee
        ? y
        : knee + (1 - knee) * (1 - exp(-(y - knee) / (1 - knee)));
    return (out * 65535).round().clamp(0, 65535).toInt();
  });
}
