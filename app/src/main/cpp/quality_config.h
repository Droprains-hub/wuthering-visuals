// Generated from 设备实测/画质200%+镜面SSR_20261116.ini. Do not edit by hand.
#pragma once

static const char* const kQualityIni = R"WUWAINI(
; ============================================================================
;  Wuthering Waves - 200% quality set + mirror SSR  (2026-11-16)
;
;  Two parts merged into one file:
;    PART A: everything at 200% of vanilla (vegetation / SSR / SSGI /
;            shadows / textures / pools)
;    PART B: mirror-grade reflection (water + ice + planar reflection +
;            global roughness clamp)
;
;  Where A and B set the same key, B (mirror) wins - listed at the bottom.
;  Roughness clamp is the single switch that makes a surface look like a
;  mirror:  0.05 = mirror-ish,  0.0 = glass everywhere,  0.15 = wet/glossy.
;  All keys verified present in libUE4.so of build 3.8.0.
;  ASCII only - do not add Chinese comments to this file.
; ============================================================================

[SystemSettings]
r.Kuro.Foliage.NearCullDistanceMax=13000
r.Kuro.Foliage.NearCullDistanceMin=13000
r.Kuro.Foliage.MobileNearCullDistanceMax=13000
r.Kuro.Foliage.MobileNearCullDistanceMin=13000
r.Kuro.Foliage.MiddleCullDistanceMax=21000
r.Kuro.Foliage.MiddleCullDistanceMin=21000
r.Kuro.Foliage.MobileMiddleCullDistanceMax=21000
r.Kuro.Foliage.MobileMiddleCullDistanceMin=21000
r.Kuro.Foliage.GrassCullDistanceMax=40000
r.Kuro.Foliage.GrassCullDistanceMin=40000
r.Kuro.Foliage.MobileGrassCullDistanceMax=40000
r.Kuro.Foliage.MobileGrassCullDistanceMin=40000
foliage.LODDistanceScale=2.0
foliage.DensityScaleLOD.DistanceScale=2.0
foliage.MinimumScreenSize=0.00125
grass.CullDistanceScale=2.0
grass.MaxCreatePerFrame=8
r.Kuro.LODDistanceScale=2.0
r.imp.SSPcScaleLod0=0.70
r.imp.SSPcScaleLod1Extra=0.60
r.imp.SSMbScaleLod0=0.70
r.imp.SSMbScaleLod1Extra=0.60
r.SSGI.Enable=1
r.SSGI.HalfRes=0
r.VolumeGI.Enable=1
r.DistanceFieldAO=1
r.AmbientOcclusion.Radius=400.0
r.AmbientOcclusion.HalfRes=0
r.AmbientOcclusion.Denoiser.ReconstructionSamples=16
r.AmbientOcclusionStaticFraction=1.0
r.AmbientOcclusionLevels=3
r.Kuro.IndirectLightIntensity=2.0
r.Shadow.MinResolution=64
r.Shadow.TexelsPerPixel=2.54
r.Shadow.RadiusThreshold=0.015
r.Shadow.WholeSceneShadowCacheMb=100
r.Shadow.FarShadowStaticMeshLODBias=0
r.DistanceFieldShadowing=1
r.ContactShadows=1
r.MaxAnisotropy=8
r.VT.MaxAnisotropy=8
r.Streaming.MipBias=-1.0
r.MipMapLODBias=-1.0
r.Streaming.MaxEffectiveScreenSize=0
r.Kuro.TextureRuntimeLODBiasOverride=0
r.Mobile.VirtualTextures=1
r.Streaming.UseAllMips=1
r.Streaming.PoolSize=800
r.Streaming.KuroExtraPoolSize=400
r.Streaming.PoolSizeExtraForTexture2DArray=256
r.VT.PoolSizeScale=2.0
r.Streaming.FramesForFullUpdate=1

; ---- PART B: mirror-grade reflection (overrides / additions) ----
r.Water.SingleLayer.SSR=1
r.Water.SingleLayer.RTR=1
r.Water.SingleLayer.RTR.ScreenPercentage=100.0
r.Water.SingleLayer.Reflection.DownsampleCheckerboard=0
r.Water.SingleLayer.RefractionFullPrecision=1
r.Water.SingleLayer.RefractionDownsampleFactor=1
r.Water.SingleLayer.Depth=1
r.Mobile.WaterSSR=1
r.Mobile.WaterSSRStep=64
r.Mobile.WaterUseSSRProxy=1
r.Mobile.WaterTAAWeight=1.0
r.Mobile.DisableWaterVertexFog=0
r.Mobile.KuroBlendWaterDepthDownSample=0
r.Mobile.SubmitDepthAfterBlendWaterDepth=1
r.ParallelSingleLayerWaterPass=1
r.Mobile.SSR=1
r.Mobile.SSRLowPrecisionDepth=0
r.Mobile.UseScreenPassSSR=1
r.Mobile.UseScreenPassSSRStencilCulling=0
r.MobileSSR.Taa=1
r.MobileSSR.Hzb=1
r.SSR.MaxRoughness=1.0
r.SSR.HalfResSceneColor=0
r.SSR.Temporal=1
r.SSR.Stencil=1
r.SSR.Ultra.MaxIterations=128
r.SSR.Ultra.RelativeDepthThickness=0.05
r.SSR.Ultra.NumThicknessStepsToDetermineCertainty=3
r.Roughness.Max=0.05
r.Roughness.Min=0.0
r.MinRoughnessOverride=0.0
r.DiffuseIndirect.MinIndirectSpecularRoughness=0.0
r.ReflectionEnvironmentBeginMixingRoughness=0.0
r.ReflectionEnvironmentEndMixingRoughness=1.0
r.MobileRoughnessThreshold=0.0
r.Mobile.GenRayBufferPass.RoughnessThreshold=0.0
r.Mobile.PlanarReflectionMode=1
r.PlanarReflection.ForceSync=1
r.Kuro.PlanarReflection.MaxScreenPercentage=100.0
r.Kuro.PlanarReflection.DynamicResolution.MaxScreenPercentage=100.0
r.Kuro.PlanarReflection.MaxCountPerFrame=8
r.Kuro.PlanarReflection.MinCaptureInterval=0.0
r.Kuro.PlanarReflection.RenderDecals=1
r.Kuro.PlanarReflection.RenderFX=1
r.Kuro.PlanarReflection.RenderFog=1
r.Kuro.PlanarReflection.RenderDynamicShadows=1
r.Kuro.PlanarReflection.RenderAtmosphere=1
r.Kuro.PlanarReflection.RenderKuroCloud=1
r.Kuro.PlanarReflection.RenderGodRay=1
r.Kuro.PlanarReflection.RenderDataDistortion=1
r.Kuro.PlanarReflection.EnableGaussianPrefilter=1
r.Kuro.PlanarReflection.Shadow.ResolutionScale=1.0
r.Kuro.PlanarReflection.Shadow.DistanceScale=1.0
r.ReflectionCaptureResolution=512
r.SkyLight.RealTimeReflectionCapture=1
r.Mobile.DisbaleReflectionCapturesLightGrid=0
r.DoTiledReflections=1

)WUWAINI";
