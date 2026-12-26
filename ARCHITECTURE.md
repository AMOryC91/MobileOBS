# Архитектура
- app -> core, domain, data, media
- data -> domain
- media -> domain, native
- domain, core, native не зависят от модулей проекта

UI (MVVM) -> интерфейсы domain -> реализации data.
Планируемый общий pipeline: Capture -> Composition -> Audio Mix -> A/V Sync -> Encode -> Record/Stream.

0.4.0: VirtualDisplay -> SurfaceTexture -> Compositor (слои из SceneBus) -> MediaCodec.

## v0.4.2 Camera (не собиралась и не проверялась на устройстве)
- CameraHub (Camera2) отдаёт кадры одной камеры в композиторы предпросмотра и записи.
- Слой «Камера»: выбор камеры, формы и GPU-маска, рамка, заполнение, зеркало, поворот.
- Не сделано: две камеры одновременно, выбор разрешения и FPS.
