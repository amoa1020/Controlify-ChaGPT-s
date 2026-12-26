/*
 * Copyright (C) 2026 isXander
 * This file is part of Controlify.
 *
 * SPDX-License-Identifier: LGPL-3.0-or-later
 */
package dev.isxander.controlify.impl.driver.sdl;

import dev.isxander.controlify.impl.platform.main.PlatformMainUtil;
import dev.isxander.controlify.impl.utils.CUtil;
import dev.isxander.controlify.impl.utils.Platform;
import dev.isxander.controlify.impl.utils.log.ControlifyLogger;
import dev.isxander.sdl.Sdl;
import dev.isxander.sdl.SdlLoader;
import dev.isxander.sdl.SdlVersion;
import org.apache.commons.io.function.IOSupplier;

import dev.isxander.controlify.impl.utils.ServiceUtil;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;
import java.util.List;

import static dev.isxander.sdl.SdlHints.*;
import static dev.isxander.sdl.SdlInit.*;

public class SDLNativesLoader {
	private static final boolean LWJGL_SDL_AVAILABLE = /*? if >=26.3 {*/ true /*?} else {*/ /*false *//*?}*/;
	private static final boolean NATIVES_IN_JAR = /*? if natives_in_jar {*/ true /*?} else {*/ /*false *//*?}*/;

	private static final String NATIVE_SDL_NAME = System.mapLibraryName("SDL3");
	private static final String NATIVE_SDL_PATH = Platform.getResourcePrefix() + "/" + NATIVE_SDL_NAME;

	private static final ControlifyLogger LOGGER = CUtil.LOGGER.createSubLogger("SDLNativesLoader");

	public static Sdl load(boolean bypassSteamInput) {
		List<SdlLoader> serviceLoader = ServiceUtil.loadAll(SdlLoader.class);

		LOGGER.debugLog("Using in-jar SDL path {}", NATIVE_SDL_PATH);

		Sdl sdl = loadFromConfiguredSystemPath(serviceLoader)
			.or(() -> loadFromControlifyNatives(serviceLoader))
			.or(() -> loadFromLwjgl(serviceLoader))
			.or(() -> loadFromNativesInJar(serviceLoader))
			.or(() -> loadFromSystem(serviceLoader))
			.orElseThrow(() -> new IllegalStateException("Could not load SDL natives"));

		startSdl(sdl, bypassSteamInput);

		return sdl;
	}

	/**
	 * ProsperoCraft (and other custom launchers) can provide an SDL3 build with
	 * platform-specific controller drivers. Honour that explicit choice before
	 * loading Controlify's bundled desktop SDL, which may load successfully but
	 * cannot enumerate controllers on the target platform.
	 */
	private static Optional<Sdl> loadFromConfiguredSystemPath(List<SdlLoader> serviceLoader) {
		String configuredPath = System.getProperty("dev.isxander.sdl.library");
		if (configuredPath == null || configuredPath.isBlank()) {
			return Optional.empty();
		}

		SdlLoader sdlLoader = serviceLoader.stream()
			.filter(loader -> loader.name().equals("ffm"))
			.findAny().orElse(null);
		if (sdlLoader == null) {
			throw new IllegalStateException("A custom SDL3 library was configured, but the FFM SDL loader is unavailable");
		}

		Path path = Path.of(configuredPath);
		if (!Files.isRegularFile(path)) {
			throw new IllegalStateException("Configured SDL3 library does not exist or is not a file: " + path);
		}

		try {
			Sdl sdl = sdlLoader.create(path);
			if (sdl == null) {
				throw new IllegalStateException("SDL loader returned null for configured library: " + path);
			}
			LOGGER.log("Loaded SDL from configured path: {}", path);
			return Optional.of(sdl);
		} catch (Exception | LinkageError e) {
			throw new IllegalStateException("Failed to load SDL3 from configured path: " + path, e);
		}
	}

	private static Optional<Sdl> loadFromControlifyNatives(List<SdlLoader> serviceLoader) {
		SdlLoader sdlLoader = serviceLoader.stream()
			.filter(loader -> loader.name().equals("ffm"))
			.findAny().orElse(null);

		if (sdlLoader == null) {
			return Optional.empty();
		}

		Optional<Sdl> sdl = PlatformMainUtil.getModFileInputStream("controlify_natives", NATIVE_SDL_PATH)
			.flatMap(path -> loadFromInputStream(sdlLoader, path));

		sdl.ifPresent(_ -> LOGGER.log("Loaded SDL from controlify_natives"));

		return sdl;
	}

	private static Optional<Sdl> loadFromLwjgl(List<SdlLoader> serviceLoader) {
		if (!LWJGL_SDL_AVAILABLE) {
			return Optional.empty();
		}

		return Optional.empty();
	}

	private static Optional<Sdl> loadFromNativesInJar(List<SdlLoader> serviceLoader) {
		if (!NATIVES_IN_JAR) {
			return Optional.empty();
		}

		SdlLoader sdlLoader = serviceLoader.stream()
			.filter(loader -> loader.name().equals("ffm"))
			.findAny().orElse(null);

		if (sdlLoader == null) {
			return Optional.empty();
		}

		Optional<Sdl> sdl =  PlatformMainUtil.getModFileInputStream("controlify", NATIVE_SDL_PATH)
			.flatMap(path -> loadFromInputStream(sdlLoader, path));

		sdl.ifPresent(_ -> LOGGER.log("Loaded SDL from controlify"));

		return sdl;
	}

	private static Optional<Sdl> loadFromInputStream(SdlLoader sdlLoader, IOSupplier<InputStream> supplier) {
		Path temporaryFile = null;
		try(InputStream is = supplier.get()) {
			temporaryFile = Files.createTempFile("controlify-native-", NATIVE_SDL_NAME);

			Files.copy(
				is,
				temporaryFile,
				StandardCopyOption.REPLACE_EXISTING
			);
		} catch (IOException e) {
			LOGGER.error("Failed to copy from input stream -> {}", e, temporaryFile);
			return Optional.empty();
		}

		temporaryFile.toFile().deleteOnExit();

		try {
			return Optional.of(sdlLoader.create(temporaryFile));
		} catch (Exception e) {
			LOGGER.error("Failed to bind SDL from input stream", e);
			return Optional.empty();
		}
	}

	private static Optional<Sdl> loadFromSystem(List<SdlLoader> serviceLoader) {
		SdlLoader sdlLoader = serviceLoader.stream()
			.filter(loader -> loader.name().equals("ffm"))
			.findAny().orElse(null);

		if (sdlLoader == null) {
			return Optional.empty();
		}

		try {
			Optional<Sdl> sdl = Optional.ofNullable(sdlLoader.create());
			sdl.ifPresent(_ -> LOGGER.log("Loaded SDL from system"));
			return sdl;
		} catch (UnsatisfiedLinkError e) {
			LOGGER.warn("System did not provide SDL", e);
			return Optional.empty();
		}
	}

	private static void startSdl(Sdl sdl, boolean bypassSteamInput) {
		SdlVersion.SdlVersionNumber nativesVersion = SdlVersion.SdlVersionNumber.fromPacked(sdl.version().SDL_GetVersion());
		SdlVersion.SdlVersionNumber javaVersion = sdl.version().SDL_GetJavaBindingsVersion();
		LOGGER.log("Loading SDL3 version: {}. Java bindings targeting: {}", nativesVersion, javaVersion);
		if (!nativesVersion.equals(javaVersion)) {
			LOGGER.warn("SDL3 NATIVE LIBRARY VERSION MISMATCH! Java bindings are targeting a different version of SDL3 than the loaded native library. This may cause issues.");
		}

		sdl.hints().SDL_SetHint(SDL_HINT_JOYSTICK_GAMEINPUT, "1");
		sdl.hints().SDL_SetHint(SDL_HINT_JOYSTICK_HIDAPI, "1");
		sdl.hints().SDL_SetHint(SDL_HINT_JOYSTICK_ENHANCED_REPORTS, "1");
		sdl.hints().SDL_SetHint(SDL_HINT_JOYSTICK_HIDAPI_STEAM, "1");
		sdl.hints().SDL_SetHint(SDL_HINT_JOYSTICK_ROG_CHAKRAM, "1");
		sdl.hints().SDL_SetHint(SDL_HINT_JOYSTICK_ALLOW_BACKGROUND_EVENTS, "1");
		sdl.hints().SDL_SetHint(SDL_HINT_JOYSTICK_LINUX_DEADZONES, "1");

		if (bypassSteamInput) {
			// Steam sets these if the game is launched via the client.
			// It's intended to make sure the game sees Steam Input instead of the raw device. We don't want that.
			sdl.hints().SDL_SetHintWithPriority(SDL_HINT_GAMECONTROLLER_IGNORE_DEVICES, "", SDL_HINT_OVERRIDE);
			// This works even though SDL has its own environment cache: the joystick code reads this
			// variable directly from the process environment, so unsetting it here bypasses the cache.
			sdl.stdinc().SDL_unsetenv_unsafe("SDL_GAMECONTROLLER_ALLOW_STEAM_VIRTUAL_GAMEPAD");
		} else {
			LOGGER.log("Not bypassing Steam Input, as configured");
		}

		// initialise SDL with just joystick and gamecontroller subsystems
		if (!sdl.init().SDL_Init(SDL_INIT_JOYSTICK | SDL_INIT_GAMEPAD | SDL_INIT_EVENTS)) {
			LOGGER.error("Failed to initialise SDL3: {}", sdl.error().SDL_GetError());
			throw new RuntimeException("Failed to initialise SDL3: " + sdl.error().SDL_GetError());
		}

		if (!sdl.init().SDL_InitSubSystem(SDL_INIT_AUDIO)) {
			LOGGER.warn("Failed to initialise SDL3's audio subsystem, continuing without audio: {}", sdl.error().SDL_GetError());
		}

		LOGGER.log("Successfully initialised SDL subsystems");
	}
}
