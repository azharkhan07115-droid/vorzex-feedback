import 'dart:typed_data';
import 'dart:ui' as ui;

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'engine.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  runApp(
    MaterialApp(
      debugShowCheckedModeBanner: false,
      theme: ThemeData.dark(useMaterial3: true).copyWith(
        sliderTheme: const SliderThemeData(
          activeTrackColor: gold,
          thumbColor: gold,
          trackHeight: 2,
        ),
      ),
      home: const Camera(),
    ),
  );
}

const gold = Color(0xffffd375);
const channel = MethodChannel('axiom/lens');

class Camera extends StatefulWidget {
  const Camera({super.key});
  @override
  State<Camera> createState() => _CameraState();
}

class _CameraState extends State<Camera> with WidgetsBindingObserver {
  double shadows = .22,
      highlights = .18,
      ev = 0,
      zoom = 1,
      maxZoom = 1,
      ratio = .75;
  bool busy = false,
      ready = false,
      front = false,
      grid = false,
      edit = false,
      raw = false,
      active = true,
      preferRaw = true;
  String status = 'Opening camera…', last = '';
  bool enhanced = true;
  int epoch = 0;
  Offset? point;
  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    channel.setMethodCallHandler((call) async {
      if (call.method == 'shutter' && mounted && active) await snap();
    });
    open();
  }

  @override
  void dispose() {
    channel.setMethodCallHandler(null);
    WidgetsBinding.instance.removeObserver(this);
    epoch++;
    channel.invokeMethod('close');
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState s) {
    if (s == AppLifecycleState.paused) {
      active = false;
      epoch++;
      ready = false;
      channel.invokeMethod('close');
    }
    if (s == AppLifecycleState.resumed && !active) {
      active = true;
      open();
    }
  }

  Future<void> open() async {
    final id = ++epoch;
    setState(() {
      ready = false;
      status = 'Opening camera…';
      zoom = 1;
    });
    try {
      final m = (await channel.invokeMapMethod<String, int>('device'))!;
      if (!mounted || epoch != id) return;
      final p = Profile.choose(
        m['ram']!,
        m['free']!,
        m['cores']!,
        m['heap']!,
        m['mhz']!,
      );
      final r = (await channel.invokeMapMethod<String, dynamic>('open', {
        'mp': p.megapixels,
        'front': front,
        'raw': preferRaw,
      }))!;
      if (!mounted || epoch != id) return;
      setState(() {
        ready = true;
        maxZoom = (r['zoom'] as num).toDouble();
        raw = r['raw'];
        if (preferRaw && !raw) {
          preferRaw = false;
          notice('RAW unavailable · camera supplied JPEG');
        }
        ratio = r['ratio'];
        status = r['preview'] as String;
      });
    } catch (e) {
      if (mounted && id == epoch)
        setState(
          () => status = e is PlatformException
              ? e.message ?? 'Unavailable'
              : 'Camera unavailable',
        );
    }
  }

  void notice(String msg) {
    if (mounted) {
      ScaffoldMessenger.of(context)
        ..clearSnackBars()
        ..showSnackBar(SnackBar(content: Text(msg), behavior: SnackBarBehavior.floating,
            margin: const EdgeInsets.fromLTRB(12,0,12,138),duration: const Duration(seconds: 2)));
    }
  }

  Future<void> enhanceExisting() async {
    if (busy) return;
    setState(() => busy = true);
    try {
      final r = await channel.invokeMapMethod<String, dynamic>('enhance', {
        'curve': Int32List.fromList(curve(shadows, highlights, ev)),
      });
      if (r == null || !mounted) return;
      last = r['uri'];
      notice('Enhanced copy saved · Pictures/Axiom');
    } on PlatformException catch (e) {
      notice(e.message ?? 'Could not enhance photo');
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  Future<void> snap() async {
    if (!ready || busy) return;
    setState(() => busy = true);
    HapticFeedback.mediumImpact();
    try {
      final r = (await channel.invokeMapMethod<String, dynamic>('shoot', {
        'curve': Int32List.fromList(curve(shadows, highlights, ev)),
        'direct': !raw && !enhanced,
      }))!;
      last = r['uri'];
      notice(
        "Saved  ·  ${(r['bytes'] / 1000000).toStringAsFixed(2)} MB  ·  ${raw ? 'RAW → JPEG' : 'JPEG'}",
      );
    } catch (e) {
      if (e is PlatformException && e.code == 'raw_failed' && mounted && active) {
        preferRaw = false;
        enhanced = true;
        await open();
        notice('RAW processing unavailable. JPEG selected · tap again.');
        return;
      }
      notice(
        e is PlatformException
            ? e.message ?? 'Capture failed'
            : 'Capture failed',
      );
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  Widget glass(Widget child) => ClipRRect(
    borderRadius: BorderRadius.circular(30),
    child: BackdropFilter(
      filter: ui.ImageFilter.blur(sigmaX: 16, sigmaY: 16),
      child: Container(
        decoration: BoxDecoration(
          border: Border.all(color: Colors.white24),
          borderRadius: BorderRadius.circular(30),
          gradient: const LinearGradient(
            begin: Alignment.topLeft,
            end: Alignment.bottomRight,
            colors: [Color(0x993b4049), Color(0xbb14151a)],
          ),
        ),
        child: child,
      ),
    ),
  );
  Widget icon(IconData i, String name, VoidCallback? f, [bool on = false]) =>
      IconButton(
        tooltip: name,
        onPressed: f,
        icon: Icon(i, color: on ? gold : null),
      );
  Widget adjust(
    String name,
    double value,
    ValueChanged<double> change, [
    double low = 0,
  ]) => Row(
    children: [
      SizedBox(width: 85, child: Text(name)),
      Expanded(
        child: Slider(
          min: low,
          value: value,
          onChanged: (v) => setState(() {
            enhanced = true;
            change(v);
          }),
        ),
      ),
      Text(value.toStringAsFixed(2)),
    ],
  );
  @override
  Widget build(BuildContext context) => Scaffold(
    backgroundColor: const Color(0xff08090b),
    body: SafeArea(
      child: Column(
        children: [
          Padding(
            padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 6),
            child: Row(
              children: [
                icon(Icons.add_photo_alternate_outlined, 'Enhance an existing photo', busy ? null : enhanceExisting),
                if (MediaQuery.sizeOf(context).width >= 365)
                  const Text('AXIOM', style: TextStyle(letterSpacing: 2, fontWeight: FontWeight.bold)),
                const Spacer(),
                icon(
                  Icons.grid_3x3,
                  'Grid',
                  () => setState(() => grid = !grid),
                  grid,
                ),
                icon(
                  enhanced ? Icons.auto_awesome : Icons.eco_outlined,
                  'Original / Axiom',
                  busy || !ready || raw
                      ? null
                      : () => setState(() => enhanced = !enhanced),
                  enhanced && !raw,
                ),
                icon(
                  Icons.raw_on,
                  'Prefer sensor RAW',
                  busy || !ready
                      ? null
                      : () {
                          preferRaw = !preferRaw;
                          open();
                        },
                  preferRaw,
                ),
                icon(
                  Icons.tune,
                  'Saved photo lighting',
                  () => setState(() => edit = !edit),
                  edit,
                ),
              ],
            ),
          ),
          Expanded(
            child: Stack(
              alignment: Alignment.center,
              children: [
                Center(
                  child: AspectRatio(
                    aspectRatio: ratio,
                    child: Stack(
                      fit: StackFit.expand,
                      children: [
                        const AndroidView(viewType: 'axiom/preview'),
                        if (ready && !busy)
                          LayoutBuilder(
                            builder: (context, box) => GestureDetector(
                              behavior: HitTestBehavior.opaque,
                              onTapUp: (event) async {
                                final pos = event.localPosition;
                                setState(() => point = pos);
                                try {
                                  await channel.invokeMethod('focus', {
                                    'u': pos.dx / box.maxWidth,
                                    'v': pos.dy / box.maxHeight,
                                  });
                                } catch (_) {
                                  notice('Focus unavailable on this lens');
                                }
                                await Future<void>.delayed(
                                  const Duration(milliseconds: 950),
                                );
                                if (mounted && point == pos)
                                  setState(() => point = null);
                              },
                              child: Stack(
                                children: [
                                  if (point != null)
                                    Positioned(
                                      left: point!.dx - 30,
                                      top: point!.dy - 30,
                                      child: Container(
                                        width: 60,
                                        height: 60,
                                        decoration: BoxDecoration(
                                          border: Border.all(
                                            color: gold,
                                            width: 1.6,
                                          ),
                                          borderRadius: BorderRadius.circular(
                                            13,
                                          ),
                                        ),
                                      ),
                                    ),
                                ],
                              ),
                            ),
                          ),
                        if (grid)
                          for (final d in [1 / 3, 2 / 3]) ...[
                            Align(
                              alignment: Alignment(d * 2 - 1, 0),
                              child: Container(
                                width: .6,
                                color: Colors.white54,
                              ),
                            ),
                            Align(
                              alignment: Alignment(0, d * 2 - 1),
                              child: Container(
                                height: .6,
                                color: Colors.white54,
                              ),
                            ),
                          ],
                      ],
                    ),
                  ),
                ),
                if (!ready)
                  Center(
                    child: glass(
                      TextButton(
                        onPressed: busy
                            ? null
                            : () {
                                front = false;
                                preferRaw = false;
                                open();
                              },
                        child: const Text('Retry rear JPEG'),
                      ),
                    ),
                  ),
                Positioned(
                  bottom: 10,
                  left: 18,
                  right: 18,
                  child: Center(
                    child: edit
                        ? glass(
                            Padding(
                              padding: const EdgeInsets.symmetric(
                                horizontal: 18,
                                vertical: 8,
                              ),
                              child: Column(
                                mainAxisSize: MainAxisSize.min,
                                children: [
                                  const Text(
                                    'SAVED PHOTO',
                                    style: TextStyle(
                                      color: gold,
                                      letterSpacing: 2,
                                      fontSize: 11,
                                    ),
                                  ),
                                  adjust(
                                    'Shadows',
                                    shadows,
                                    (v) => shadows = v,
                                  ),
                                  adjust(
                                    'Highlights',
                                    highlights,
                                    (v) => highlights = v,
                                  ),
                                  adjust('Light EV', ev, (v) => ev = v, -1),
                                ],
                              ),
                            ),
                          )
                        : glass(
                            Row(
                              mainAxisSize: MainAxisSize.min,
                              children: [
                                for (final v in [1, 2, 3, 5])
                                  if (v <= maxZoom)
                                    TextButton(
                                      onPressed: ready && !busy
                                          ? () async {
                                              try {
                                                await channel.invokeMethod(
                                                  'zoom',
                                                  v,
                                                );
                                                if (mounted)
                                                  setState(
                                                    () => zoom = v.toDouble(),
                                                  );
                                              } catch (_) {
                                                notice('Zoom unavailable');
                                              }
                                            }
                                          : null,
                                      child: Text(
                                        '$v×',
                                        style: TextStyle(
                                          color: zoom == v
                                              ? gold
                                              : Colors.white,
                                        ),
                                      ),
                                    ),
                              ],
                            ),
                          ),
                  ),
                ),
              ],
            ),
          ),
          Padding(
            padding: const EdgeInsets.all(10),
            child: Text(
              ready
                  ? (raw
                        ? "RAW   ·   AXIOM"
                        : enhanced
                        ? "JPEG   ·   AXIOM"
                        : "JPEG   ·   ORIGINAL") + "   ·   $status"
                  : status,
              textAlign: TextAlign.center,
              maxLines: 2,
              style: const TextStyle(
                fontSize: 11,
                letterSpacing: 1.4,
                color: gold,
              ),
            ),
          ),
          Row(
            mainAxisAlignment: MainAxisAlignment.spaceEvenly,
            children: [
              glass(
                icon(
                  Icons.photo_library_outlined,
                  'Last photo',
                  last.isEmpty
                      ? null
                      : () async {
                          try {
                            await channel.invokeMethod('view', last);
                          } catch (_) {
                            notice('Open Pictures/Axiom in Gallery');
                          }
                        },
                ),
              ),
              Semantics(
                label: 'Take photo',
                button: true,
                child: GestureDetector(
                  onTap: snap,
                  child: Container(
                    width: 78,
                    height: 78,
                    padding: const EdgeInsets.all(5),
                    decoration: BoxDecoration(
                      shape: BoxShape.circle,
                      border: Border.all(color: Colors.white, width: 3),
                    ),
                    child: busy
                        ? const CircularProgressIndicator(color: gold)
                        : ColoredBoxRound(ready),
                  ),
                ),
              ),
              glass(
                icon(
                  Icons.cameraswitch_outlined,
                  'Switch camera',
                  busy || !ready
                      ? null
                      : () {
                          front = !front;
                          open();
                        },
                ),
              ),
            ],
          ),
          const SizedBox(height: 20),
        ],
      ),
    ),
  );
}

class ColoredBoxRound extends StatelessWidget {
  final bool ready;
  const ColoredBoxRound(this.ready, {super.key});
  @override
  Widget build(BuildContext context) => DecoratedBox(
    decoration: BoxDecoration(
      shape: BoxShape.circle,
      color: ready ? Colors.white : Colors.white30,
    ),
  );
}
