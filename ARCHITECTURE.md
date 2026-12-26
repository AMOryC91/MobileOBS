# Архитектура
- app -> core, domain, data, media
- data -> domain
- media -> domain, native
- domain, core, native не зависят от модулей проекта

UI (MVVM) -> интерфейсы domain -> реализации data.
Планируемый общий pipeline: Capture -> Composition -> Audio Mix -> A/V Sync -> Encode -> Record/Stream.

0.4.0: VirtualDisplay -> SurfaceTexture -> Compositor (слои из SceneBus) -> MediaCodec.
