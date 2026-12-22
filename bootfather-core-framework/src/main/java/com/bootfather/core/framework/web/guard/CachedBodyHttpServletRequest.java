package com.bootfather.core.framework.web.guard;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.SequenceInputStream;
import java.nio.charset.StandardCharsets;

/**
 * 轻量级可重复读取请求体包装器（仅对不超过 1MB 的文本/JSON 写请求缓存字节，支撑 {@link RepeatSubmit} 载荷指纹计算）。
 *
 * <p>为何设置 1MB 内存上限并在超限时自动回退流式直通：防止大体积文件上传或恶意大包触发堆内存溢出，
 * 同时确保普通 JSON 业务提交既可被防重拦截器计算 SHA-256 指纹，又能完整交由 Spring MVC 反序列化。</p>
 */
public class CachedBodyHttpServletRequest extends HttpServletRequestWrapper {

    /** 允许在堆内缓存的最大请求体字节数（1 MB）。 */
    public static final int MAX_CACHED_BYTES = 1024 * 1024;

    private final byte[] cachedBody;
    private final boolean overflowed;
    private final InputStream overflowStream;

    public CachedBodyHttpServletRequest(HttpServletRequest request) throws IOException {
        super(request);
        InputStream raw = request.getInputStream();
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int total = 0;
        boolean exceeded = false;
        int read;
        while ((read = raw.read(chunk)) != -1) {
            total += read;
            if (total > MAX_CACHED_BYTES) {
                buffer.write(chunk, 0, read);
                exceeded = true;
                break;
            }
            buffer.write(chunk, 0, read);
        }
        if (exceeded) {
            this.cachedBody = new byte[0];
            this.overflowed = true;
            this.overflowStream = new SequenceInputStream(new ByteArrayInputStream(buffer.toByteArray()), raw);
        } else {
            this.cachedBody = buffer.toByteArray();
            this.overflowed = false;
            this.overflowStream = null;
        }
    }

    /**
     * 获取缓存的原始请求体字节数组（超限时返回空数组）。
     *
     * @return 请求体字节快照
     */
    public byte[] getCachedBodyBytes() {
        return cachedBody;
    }

    /**
     * 指示请求体是否超出缓存上限而回退为流式透传。
     *
     * @return 超限返回 {@code true}
     */
    public boolean isOverflowed() {
        return overflowed;
    }

    @Override
    public ServletInputStream getInputStream() {
        InputStream source = overflowed ? overflowStream : new ByteArrayInputStream(cachedBody);
        return new ReplayServletInputStream(source);
    }

    @Override
    public BufferedReader getReader() {
        String encoding = getCharacterEncoding();
        java.nio.charset.Charset charset = (encoding == null || encoding.isBlank())
                ? StandardCharsets.UTF_8
                : java.nio.charset.Charset.forName(encoding);
        return new BufferedReader(new InputStreamReader(getInputStream(), charset));
    }

    private static final class ReplayServletInputStream extends ServletInputStream {

        private final InputStream delegate;
        private boolean finished;

        private ReplayServletInputStream(InputStream delegate) {
            this.delegate = delegate;
        }

        @Override
        public int read() throws IOException {
            int data = delegate.read();
            if (data == -1) {
                finished = true;
            }
            return data;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int count = delegate.read(b, off, len);
            if (count == -1) {
                finished = true;
            }
            return count;
        }

        @Override
        public boolean isFinished() {
            return finished;
        }

        @Override
        public boolean isReady() {
            return true;
        }

        @Override
        public void setReadListener(ReadListener readListener) {
            // 同步 Servlet 流不支持异步回调注册
        }
    }
}
