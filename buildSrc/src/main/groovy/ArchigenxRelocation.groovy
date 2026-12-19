// Item 445：ArchiGenX onnxruntime 重定位实现（build-only，仅 relocateArchigenx 任务调用，不随产品发布）。
// 放在 buildSrc：buildSrc 先于主构建编译，asm-commons 依赖与这些类自动进入主构建的 buildscript classpath。
// （主 build.gradle 顶部的 buildscript{} 解析不到脚本内定义类的编译期依赖，CI 实测 unable to resolve class。）
// 用 ASM ClassRemapper 把 ai.onnxruntime 重写为 com.yumo233.archigenx.shaded.ai.onnxruntime：
//   - 类常量池内部名 / 描述符；字符串常量里的包名；META-INF/services 条目名与内容；
//   - 随包 native 资源整体挪到 shaded 路径。
// 输出确定性：固定条目时间戳 + 按名排序条目 + 保留原条目压缩方式 => 跨 CI 运行 SHA-256 稳定。

class ArchigenxRelocation {

    static final String OLD_INTERNAL_PREFIX = 'ai/onnxruntime'
    static final String SHADED_ROOT = 'com/yumo233/archigenx/shaded/'
    // 固定条目时间戳，保证输出 jar 的确定性（与源 jar 的时间无关）。
    static final long FIXED_ENTRY_TIME = java.time.Instant.parse('2021-01-01T00:00:00Z').toEpochMilli()

    static String shadeInternalName(String s) {
        if (s == null) return null
        if (s == OLD_INTERNAL_PREFIX || s.startsWith(OLD_INTERNAL_PREFIX + '/')) return SHADED_ROOT + s
        return s
    }

    // 字符串常量里的包名：点号（ai.onnxruntime）与斜杠（ai/onnxruntime）两种形态都挪。
    static String remapString(String s) {
        if (s == null) return null
        if (s.indexOf('ai.onnxruntime') < 0 && s.indexOf('ai/onnxruntime') < 0) return s
        s = s.replace('ai.onnxruntime', 'com.yumo233.archigenx.shaded.ai.onnxruntime')
        s = s.replace('ai/onnxruntime', 'com/yumo233/archigenx/shaded/ai/onnxruntime')
        return s
    }

    static byte[] remapClassBytes(byte[] data) {
        def reader = new org.objectweb.asm.ClassReader(data)
        def writer = new org.objectweb.asm.ClassWriter(reader, 0)
        def cv = new OnnxClassRemapper(writer, new OnnxPackageRemapper())
        reader.accept(cv, 0)
        return writer.toByteArray()
    }

    static java.util.zip.ZipEntry shadedEntry(String outName, java.util.zip.ZipEntry src) {
        def ze = new java.util.zip.ZipEntry(outName)
        ze.time = FIXED_ENTRY_TIME
        ze.method = src.method
        return ze
    }

    // STORED 条目 JDK ZipOutputStream 要求 putNextEntry 前就有准确的 size/compressedSize/crc
    // （CI 实测 ZipException: STORED entry missing size, compressed size, or crc-32）。
    // 内容被重写的条目（类/服务）按新数据算 size/crc；原样搬运的条目按源条目值抄。
    // DEFLATED 条目无需声明，ZipOutputStream 自行计算。
    static void sealStored(java.util.zip.ZipEntry ze, java.util.zip.ZipEntry src, byte[] data) {
        if (ze.method != java.util.zip.ZipEntry.STORED) return
        if (data != null) {
            def crc = new java.util.zip.CRC32()
            crc.update(data)
            ze.size = data.length
            ze.compressedSize = data.length
            ze.crc = crc.value
        } else {
            ze.size = src.size
            ze.compressedSize = src.compressedSize
            ze.crc = src.crc
        }
    }

    static byte[] readEntry(java.util.zip.ZipFile zin, java.util.zip.ZipEntry entry) {
        def ins = zin.getInputStream(entry)
        try {
            def bos = new ByteArrayOutputStream()
            byte[] buf = new byte[65536]
            int n
            while ((n = ins.read(buf)) > 0) bos.write(buf, 0, n)
            return bos.toByteArray()
        } finally { ins.close() }
    }

    static void copyEntry(java.util.zip.ZipFile zin, java.util.zip.ZipEntry entry, java.util.zip.ZipOutputStream zout) {
        def ins = zin.getInputStream(entry)
        try {
            byte[] buf = new byte[65536]
            int n
            while ((n = ins.read(buf)) > 0) zout.write(buf, 0, n)
        } finally { ins.close() }
    }

    static void relocate(File inJar, File outJar) {
        if (!inJar.exists()) {
            // 不用 GradleException：buildSrc 源文件没有构建脚本的 org.gradle.api 隐式导入，
            // 且此处无需依赖 gradleApi()；任务抛任何异常都会失败，语义等价。
            throw new IllegalStateException('ArchiGenX 原 jar 不存在（先跑 scripts/fetch-archigenx.sh）：' + inJar)
        }
        outJar.parentFile?.mkdirs()
        def stats = [classes: 0, renamed: 0, natives: 0, services: 0, sample: null, sampleRaw: -1, sampleShaded: -1]
        def zin = new java.util.zip.ZipFile(inJar)
        def zout = new java.util.zip.ZipOutputStream(new BufferedOutputStream(outJar.newOutputStream()))
        try {
            def entries = []
            def en = zin.entries()
            while (en.hasMoreElements()) entries.add(en.nextElement())
            entries.sort { a, b -> a.name <=> b.name }
            for (def entry : entries) {
                if (entry.directory) continue
                def name = entry.name
                def outName = name
                boolean isClass = name.endsWith('.class')
                boolean isService = name.startsWith('META-INF/services/')
                boolean inOnnxTree = name.startsWith('ai/onnxruntime/') || name.contains('/ai/onnxruntime/')

                if (isClass && name.startsWith('ai/onnxruntime/')) {
                    // onnxruntime 自己的类：重定位包名 + 改引用
                    outName = SHADED_ROOT + name
                } else if (!isClass && !isService && inOnnxTree) {
                    // native 资源 / dSYM 等随包走：挪到 shaded 路径（与类里的资源路径字符串一致）
                    outName = name.replace('ai/onnxruntime/', SHADED_ROOT + 'ai/onnxruntime/')
                    stats.natives++
                } else if (isService && name.startsWith('META-INF/services/ai.onnxruntime')) {
                    // 服务接口名（点号形态）改名
                    outName = 'META-INF/services/' + name.substring('META-INF/services/'.length()).replace('ai.onnxruntime', 'com.yumo233.archigenx.shaded.ai.onnxruntime')
                    stats.services++
                }

                if (isClass) {
                    byte[] data = remapClassBytes(readEntry(zin, entry))
                    stats.classes++
                    if (outName != name) stats.renamed++
                    if (stats.sample == null && name.startsWith('ai/onnxruntime/')) {
                        stats.sample = name + ' -> ' + outName
                        stats.sampleRaw = occurrenceCount(data, 'ai/onnxruntime'.bytes)
                        stats.sampleShaded = occurrenceCount(data, 'shaded/ai/onnxruntime'.bytes)
                    }
                    def ze = shadedEntry(outName, entry)
                    sealStored(ze, entry, data)
                    zout.putNextEntry(ze)
                    zout.write(data)
                    zout.closeEntry()
                } else if (isService) {
                    byte[] data = remapString(new String(readEntry(zin, entry), 'UTF-8')).getBytes('UTF-8')
                    def ze = shadedEntry(outName, entry)
                    sealStored(ze, entry, data)
                    zout.putNextEntry(ze)
                    zout.write(data)
                    zout.closeEntry()
                } else {
                    // 其余原样拷贝（含大体积 native 库），流式搬运不整块进堆
                    def ze = shadedEntry(outName, entry)
                    sealStored(ze, entry, null)
                    zout.putNextEntry(ze)
                    copyEntry(zin, entry, zout)
                    zout.closeEntry()
                }
            }
        } finally {
            zout.close()
            zin.close()
        }
        // 诊断（保留为 CI 证据）：确认改名与字节码重写各自生效，别让「只改时间戳」冒充重定位成功。
        println "[relocate] classes=${stats.classes} renamed=${stats.renamed} natives=${stats.natives} services=${stats.services}"
        println "[relocate] sample: ${stats.sample} rawOccurrences=${stats.sampleRaw} shadedOccurrences=${stats.sampleShaded}"
    }

    // 统计 byte[] 里 needle 出现的次数（诊断用）。
    static int occurrenceCount(byte[] hay, byte[] needle) {
        int n = 0
        outer:
        for (int i = 0; i <= hay.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (hay[i + j] != needle[j]) continue outer
            }
            n++
        }
        return n
    }
}

// 只把 ai/onnxruntime 前缀的内部名映射到 shaded 前缀，其余原样。
// 注意：ASM 9.8 实测 jar 清单里 Remapper 在 asm-commons（org.objectweb.asm.commons.Remapper），
// 核心 asm 包里没有这个类——这是前三轮 CI unable to resolve class 的根因。
// 只覆盖 map()：mapType/mapDesc/mapMethodDesc/mapSignature/mapValue 的默认实现都委托回 map()，
// 数组、描述符、签名里的包名由默认实现正确委托；自行覆盖 mapType 反而会漏掉数组形态。
class OnnxPackageRemapper extends org.objectweb.asm.commons.Remapper {
    String map(String internalName) {
        return ArchigenxRelocation.shadeInternalName(internalName)
    }
}

// ClassRemapper 子类：ClassRemapper 默认只改类型、不改普通 String 常量；这里把字符串常量里的包名一并重定位。
class OnnxClassRemapper extends org.objectweb.asm.commons.ClassRemapper {
    OnnxClassRemapper(org.objectweb.asm.ClassVisitor cv, org.objectweb.asm.commons.Remapper r) {
        super(org.objectweb.asm.Opcodes.ASM9, cv, r)
    }
    void visitLdcInsn(Object value) {
        if (value instanceof String) {
            value = ArchigenxRelocation.remapString((String) value)
        }
        super.visitLdcInsn(value)
    }
}