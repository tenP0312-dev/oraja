package bms.player.beatoraja.play.bga;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import bms.player.beatoraja.song.SongResource;
import bms.player.beatoraja.song.SongResources;
import bms.player.beatoraja.system.TimingDiagnostics;

import com.badlogic.gdx.scenes.scene2d.utils.UIUtils;
import org.bytedeco.javacv.FFmpegFrameGrabber;
import org.bytedeco.javacv.Frame;
import org.bytedeco.javacv.FrameGrabber.Exception;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.utils.GdxRuntimeException;

import static org.bytedeco.ffmpeg.global.avutil.AV_PIX_FMT_RGB24;

/**
 * ffmpegを使用した動画表示用クラス
 *
 * @author exch
 */
public class FFmpegProcessor implements MovieProcessor {
	private static final Logger logger = LoggerFactory.getLogger(FFmpegProcessor.class);
	private enum ProcessorStatus {
		TEXTURE_INACTIVE,
		TEXTURE_ACTIVE,
		DISPOSED,
	}
	enum DecoderState {
		NEW,
		INITIALIZING,
		READY,
		FAILED,
		DISPOSED,
	}

	/**
	 * 現在表示中のフレームのTexture
	 */
	private Texture showingtex;
	/**
	 * 動画のフレーム表示率(1/n)
	 */
	private int fpsd = 1;
	/**
	 * 動画再生用スレッド
	 */
	private MovieSeekThread movieseek;

	/**
	 * dispose()を呼び出した後にprocessorDisposedはtrueになる
	 */
	private volatile ProcessorStatus processorStatus = ProcessorStatus.TEXTURE_INACTIVE;

	public FFmpegProcessor(int fpsd) {
		this.fpsd = fpsd;
	}

	public void create(String filepath) {
		create(SongResources.fromPath(java.nio.file.Path.of(filepath)));
	}

	public void create(SongResource resource) {
		movieseek = new MovieSeekThread(resource);
		movieseek.start();
	}

	@Override
	public Texture getFrame(long time) {
		MovieSeekThread worker = movieseek;
		if (worker != null) worker.commands.updateTime(time);
		if (processorStatus == ProcessorStatus.TEXTURE_ACTIVE) {
			return showingtex;
		} else {
			return null;
		}
	}
	
	public void play(long time, boolean loop) {
		if (processorStatus == ProcessorStatus.DISPOSED) return;
		movieseek.commands.play(time, loop);
	}

	public void stop() {
		if (processorStatus == ProcessorStatus.DISPOSED) return;
		movieseek.exec(Command.STOP);
	}

	@Override
	public void dispose() {
		processorStatus = ProcessorStatus.DISPOSED;
		if (movieseek != null) {
			movieseek.exec(Command.HALT);
			movieseek.releaseDiagnosticBytes();
			movieseek = null;
		}

		if (showingtex != null) {
			showingtex.dispose();
			showingtex = null;
		}
	}

	/**
	 * 動画再生用スレッド
	 *
	 * @author exch
	 */
	class MovieSeekThread extends Thread {
		/**
		 * FFmpegFrameGrabber::setVideoFrameNumber
		 * 1.4.1以前のJavaCVには存在しない
		 */
		private static final Method setVideoFrameNumber;
		static {
			Method method = null;
			try {
				method = FFmpegFrameGrabber.class.getMethod("setVideoFrameNumber", int.class);
			} catch (NoSuchMethodException | SecurityException ignored) {}
			setVideoFrameNumber = method;
		}

		/**
		 * ffmpegアクセサ
		 */
		private FFmpegFrameGrabber grabber;
		/**
		 * コマンドキュー
		 */
		private final MovieCommandQueue commands = new MovieCommandQueue();

		private boolean eof = true;
		private boolean halt;
		private boolean loop;
		private volatile DecoderState decoderState = DecoderState.NEW;

		private Pixmap pixmap;
		private byte[] frameRow;
		private byte[] movieBytes;
		private java.io.File movieFile;
		private boolean uploadPending; // guarded by pixmapLock
		private long diagnosticMovieBytes;
		private boolean diagnosticBytesReleased;
		private final Object pixmapLock = new Object();
		private boolean firstFrameLogged;
		private boolean firstTextureLogged;

		private final SongResource resource;
		private final String filepath;
		
		private long offset;
		private long framecount;

		public MovieSeekThread(SongResource resource) {
			this.resource = resource;
			this.filepath = resource.displayPath();
		}

		public void run() {
			TimingDiagnostics.movieDecoderStarted();
			decoderState = DecoderState.INITIALIZING;
			logger.info("movie decoder state INITIALIZING: {}", filepath);
			boolean failed = false;
			try {
				movieFile = resource.localPath().map(path -> path.toAbsolutePath().toFile()).orElse(null);
				if (movieFile == null) {
					try (InputStream input = resource.openStream()) {
						movieBytes = input.readAllBytes();
					}
					retainDiagnosticBytes(movieBytes.length);
				}
				openGrabber();
				logger.info(
						"movie decoder started: {} format={} size={}x{} fps={} "
								+ "frames={} duration_us={}",
						filepath,
						grabber.getFormat(),
						grabber.getImageWidth(),
						grabber.getImageHeight(),
						grabber.getFrameRate(),
						grabber.getLengthInFrames(),
						grabber.getLengthInTime()
					);

				decoderState = DecoderState.READY;
				logger.info("movie decoder state READY: {}", filepath);
				offset = grabber.getTimestamp();
				Frame frame = null;
				while (!halt) {
					Command command = commands.poll();
					if (command != null) {
						processCommand(command);
						continue;
					}

					final long microtime = commands.playbackUs + offset;
					if (eof) {
						if (loop) {
							restart();
							continue;
						}
						if (processorStatus != ProcessorStatus.DISPOSED) {
							processorStatus = ProcessorStatus.TEXTURE_INACTIVE;
						}
						processCommand(waitForCommand());
						continue;
					} else if (microtime >= grabber.getTimestamp()) {
						while (microtime >= grabber.getTimestamp() || framecount % fpsd != 0) {
							frame = grabImageTimed();
							if (frame == null) {
								break;
							}
							framecount++;
							// System.out.println("time : " + grabber.getTimestamp() + " --- " + time);
						}
						if (frame == null) {
							eof = true;
						} else if (frame.image != null && frame.image[0] != null) {
							try {
								logFirstFrame(frame);
								long pixmapLockStarted = TimingDiagnostics.start();
								synchronized (pixmapLock) {
									TimingDiagnostics.finish(
											TimingDiagnostics.Metric.BGA_PIXMAP_LOCK,
											pixmapLockStarted
									);
									long copyStarted = TimingDiagnostics.start();
									try {
										if (
												pixmap == null
														|| pixmap.getWidth() != frame.imageWidth
														|| pixmap.getHeight() != frame.imageHeight
										) {
											if (pixmap != null) {
												pixmap.dispose();
											}
											pixmap = new Pixmap(
													frame.imageWidth,
													frame.imageHeight,
													Pixmap.Format.RGB888
											);
										}
										copyFrameToPixmap(frame, pixmap);
									} finally {
										TimingDiagnostics.finish(
												TimingDiagnostics.Metric.BGA_PIXMAP_COPY,
												copyStarted
										);
									}
									// The queued task reads the latest pixmap while holding this same lock.
									if (uploadPending) continue;
									uploadPending = true;
								}
								long queuedAt = TimingDiagnostics.start();
								TimingDiagnostics.bgaUploadQueued();
								try {
									Gdx.app.postRunnable(() -> {
										TimingDiagnostics.finish(
												TimingDiagnostics.Metric.BGA_RENDER_QUEUE,
												queuedAt
										);
										long textureLockStarted = TimingDiagnostics.start();
										try {
											synchronized (pixmapLock) {
												uploadPending = false;
												TimingDiagnostics.finish(
														TimingDiagnostics.Metric.BGA_TEXTURE_LOCK,
														textureLockStarted
												);
												try {
													final Pixmap p = pixmap;
													if (
															p == null
																	|| processorStatus
																			== ProcessorStatus.DISPOSED
													) {
														TimingDiagnostics.increment(
																TimingDiagnostics.Counter.BGA_UPLOAD_SKIPPED
														);
														return;
													}
													long uploadStarted = TimingDiagnostics.start();
													try {
														preparePixmapForDraw(p);
														if (
																showingtex != null
																		&& showingtex.getWidth() == p.getWidth()
																		&& showingtex.getHeight() == p.getHeight()
														) {
															showingtex.draw(p, 0, 0);
														} else {
															if (showingtex != null) {
																showingtex.dispose();
															}
															showingtex = new Texture(p);
														}
														processorStatus = ProcessorStatus.TEXTURE_ACTIVE;
													} finally {
														TimingDiagnostics.finish(
																TimingDiagnostics.Metric.BGA_TEXTURE_UPLOAD,
																uploadStarted
														);
													}
													if (!firstTextureLogged) {
														firstTextureLogged = true;
														logger.info(
																"movie first texture ready: {} size={}x{}",
																filepath,
																p.getWidth(),
																p.getHeight()
														);
													}
												} catch (Throwable e) {
													TimingDiagnostics.increment(
															TimingDiagnostics.Counter.BGA_TEXTURE_ERROR
													);
													processorStatus = ProcessorStatus.TEXTURE_INACTIVE;
													logger.error(
															"movie texture update failed: {}",
															filepath,
															e
													);
												}
											}
										} finally {
											TimingDiagnostics.bgaUploadFinished();
										}
									});
								} catch (Throwable error) {
									TimingDiagnostics.bgaUploadFinished();
									throw error;
								}
								// System.out.println("movie pixmap created : " + time);
							} catch (Throwable e) {
								throw new GdxRuntimeException("Couldn't load pixmap from image data", e);
							}
						}
					} else {
						commands.awaitFrame(grabber.getTimestamp() - offset);
					}
				}
			} catch (Throwable e) {
				failed = true;
				decoderState = DecoderState.FAILED;
				TimingDiagnostics.increment(
						TimingDiagnostics.Counter.BGA_DECODE_ERROR
				);
				logger.error("movie decode failed; decoder state FAILED: {}", filepath, e);
			} finally {
				try {
					synchronized (pixmapLock) {
						if (pixmap != null) {
							pixmap.dispose();
							pixmap = null;
						}
					}
					closeGrabber();
					logger.info("動画リソースの開放 : {}", filepath);
				} catch (Throwable e) {
					logger.error("movie resource release failed: {}", filepath, e);
				} finally {
					if (!failed) {
						decoderState = DecoderState.DISPOSED;
						logger.info("movie decoder state DISPOSED: {}", filepath);
					}
					TimingDiagnostics.movieDecoderStopped();
				}
			}
		}

		private void processCommand(Command command) throws Exception {
			switch (command) {
			case PLAY:
				loop = false;
				restart();
				break;
			case LOOP:
				loop = true;
				restart();
				break;
			case STOP:
				loop = false;
				eof = true;
				break;
			case HALT:
				halt = true;
				break;
			}
		}

		private Command waitForCommand() {
			while (true) {
				try {
					return commands.take();
				} catch (InterruptedException e) {
					logger.warn(
							"movie command wait interrupted without a queued command: {}",
							filepath,
							e
					);
				}
			}
		}

		private void openGrabber() throws Exception {
			grabber = movieFile != null ? new FFmpegFrameGrabber(movieFile)
					: new FFmpegFrameGrabber(new ByteArrayInputStream(movieBytes));
			if (UIUtils.isMac) {
				grabber.setPixelFormat(AV_PIX_FMT_RGB24);
			}
			grabber.start();
			while (grabber.getVideoBitrate() < 10) {
				final int videoStream = grabber.getVideoStream();
				try {
					if (videoStream < 5) {
						grabber.setVideoStream(videoStream + 1);
						grabber.restart();
					} else {
						grabber.setVideoStream(-1);
						grabber.restart();
						break;
					}
				} catch (Throwable e) {
					logger.warn("movie video-stream probe failed: {}", filepath, e);
				}
			}
		}

		private void reopenGrabber() throws Exception {
			logger.info("movie decoder reopen: {}", filepath);
			closeGrabber();
			openGrabber();
		}

		private void closeGrabber() throws Exception {
			if (grabber != null) {
				try {
					grabber.stop();
				} finally {
					grabber.close();
					grabber = null;
				}
			}
		}

		private Frame grabImageTimed() throws Exception {
			long timingStarted = TimingDiagnostics.start();
			try {
				return grabber.grabImage();
			} finally {
				TimingDiagnostics.finish(
						TimingDiagnostics.Metric.BGA_DECODE,
						timingStarted
				);
			}
		}

		private synchronized void retainDiagnosticBytes(long bytes) {
			if (diagnosticBytesReleased || bytes <= 0) {
				return;
			}
			diagnosticMovieBytes = bytes;
			TimingDiagnostics.movieBytesRetained(bytes);
		}

		private synchronized void releaseDiagnosticBytes() {
			if (diagnosticBytesReleased) {
				return;
			}
			diagnosticBytesReleased = true;
			TimingDiagnostics.movieBytesReleased(diagnosticMovieBytes);
			diagnosticMovieBytes = 0;
		}
		
		private void restart() throws Exception {
			if (setVideoFrameNumber != null) {
				try {
					setVideoFrameNumber.invoke(grabber, 0);
					logger.debug("movie decoder seek restart succeeded: {}", filepath);
				} catch (Throwable e) {
					logger.warn(
							"movie decoder seek restart failed; reopening: {}",
							filepath,
							e
					);
					reopenGrabber();
				}
			} else {
				try {
					grabber.restart();
					grabImageTimed();
					logger.debug("movie decoder restart succeeded: {}", filepath);
				} catch (Throwable e) {
					logger.warn(
							"movie decoder restart failed; reopening: {}",
							filepath,
							e
					);
					reopenGrabber();
				}
			}
			eof = false;
			offset = grabber.getTimestamp() - commands.playbackUs;
			framecount = 1;
			// System.out.println("movie restart - starttime : " + start);
		}

		private void logFirstFrame(Frame frame) {
			if (firstFrameLogged) {
				return;
			}
			firstFrameLogged = true;
			Object image = frame.image[0];
			if (image instanceof ByteBuffer buffer) {
				logger.info(
						"movie first frame: {} size={}x{} stride={} channels={} "
								+ "buffer={} position={} limit={} remaining={}",
						filepath,
						frame.imageWidth,
						frame.imageHeight,
						frame.imageStride,
						frame.imageChannels,
						image.getClass().getName(),
						buffer.position(),
						buffer.limit(),
						buffer.remaining()
				);
			} else {
				logger.info(
						"movie first frame: {} size={}x{} stride={} channels={} buffer={}",
						filepath,
						frame.imageWidth,
						frame.imageHeight,
						frame.imageStride,
						frame.imageChannels,
						image.getClass().getName()
				);
			}
		}

		private void copyFrameToPixmap(Frame frame, Pixmap target) {
			final ByteBuffer source = (ByteBuffer) frame.image[0];
			final ByteBuffer pixels = target.getPixels();
			final int sourceChannels = frame.imageChannels > 0
					? frame.imageChannels
					: 3;
			final int sourceStride = frame.imageStride > 0
					? frame.imageStride
					: frame.imageWidth * sourceChannels;
			final int targetChannels = 3;
			final int targetRowBytes = frame.imageWidth * targetChannels;
			if (sourceChannels == targetChannels) {
				FFmpegVideoDecoder.copy24(source, pixels, frame.imageWidth, frame.imageHeight, sourceStride);
				return;
			}
			final byte[] row = getFrameRow(targetRowBytes);

			pixels.clear();
			for (int y = 0; y < frame.imageHeight; y++) {
				for (int x = 0; x < frame.imageWidth; x++) {
					int sourceIndex = y * sourceStride + x * sourceChannels;
					int targetIndex = x * targetChannels;
					row[targetIndex] = source.get(sourceIndex);
					row[targetIndex + 1] = source.get(sourceIndex + 1);
					row[targetIndex + 2] = source.get(sourceIndex + 2);
				}
				pixels.put(row, 0, targetRowBytes);
			}
			pixels.flip();
		}

		private byte[] getFrameRow(int targetRowBytes) {
			if (frameRow == null || frameRow.length < targetRowBytes) {
				frameRow = new byte[targetRowBytes];
			}
			return frameRow;
		}

		private void preparePixmapForDraw(Pixmap target) {
			ByteBuffer pixels = target.getPixels();
			pixels.position(0);
			pixels.limit(target.getWidth() * target.getHeight() * 3);
		}

		public void exec(Command com) {
			commands.submit(com);
		}
	}

	static final class MovieCommandQueue {
		private final ArrayDeque<Command> commands = new ArrayDeque<>();
		private boolean haltRequested;
		private volatile long playbackUs;
		private volatile long wakeAtUs = Long.MAX_VALUE;

		synchronized void play(long timeMs, boolean loop) {
			playbackUs = timeMs * 1000;
			submit(loop ? Command.LOOP : Command.PLAY);
		}

		void updateTime(long timeMs) {
			long now = timeMs * 1000;
			playbackUs = now;
			if (now >= wakeAtUs) {
				synchronized (this) { notifyAll(); }
			}
		}

		// Only getFrame or a command advances the external playback clock. Publish
		// the deadline before testing the clock so an early update cannot be lost.
		synchronized void awaitFrame(long targetUs) throws InterruptedException {
			wakeAtUs = targetUs;
			try {
				while (!haltRequested && commands.isEmpty() && playbackUs < targetUs) wait();
			} finally {
				wakeAtUs = Long.MAX_VALUE;
			}
		}

		synchronized void submit(Command command) {
			if (command == Command.HALT) {
				haltRequested = true;
				commands.clear();
				commands.offerFirst(command);
			} else if (!haltRequested) {
				commands.offerLast(command);
			}
			notifyAll();
		}

		synchronized Command poll() {
			return commands.pollFirst();
		}

		synchronized Command take() throws InterruptedException {
			while (commands.isEmpty()) wait();
			return commands.removeFirst();
		}

		synchronized int size() {
			return commands.size();
		}
	}

	enum Command {
		PLAY, LOOP, STOP, HALT;
	}
	
	public interface TimerObserver {
		
		public long getMicroTime();
	}
}
