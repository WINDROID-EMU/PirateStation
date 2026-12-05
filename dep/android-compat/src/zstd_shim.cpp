#include <zstd.h>
#include <zlib.h>

#include <algorithm>
#include <cstring>

namespace {
// Custom frame header for zlib-backed zstd shim:
// [0..3] magic "DSZS" (0x53, 0x5A, 0x53, 0x44)
// [4..11] uint64_t little-endian uncompressed size
constexpr uint32_t kShimMagic = 0x535A5344u;
constexpr size_t kShimHeaderSize = 12;

constexpr size_t EncodeError(ZSTD_ErrorCode code)
{
  return static_cast<size_t>(-static_cast<ptrdiff_t>(code));
}
} // namespace

struct ZSTD_DStream_s
{
  int dummy;
};

extern "C" {

ZSTD_DStream* ZSTD_createDStream(void)
{
  return new ZSTD_DStream_s{};
}

size_t ZSTD_freeDStream(ZSTD_DStream* zds)
{
  delete zds;
  return 0;
}

size_t ZSTD_initDStream(ZSTD_DStream*)
{
  return 0;
}

size_t ZSTD_decompressStream(ZSTD_DStream*, ZSTD_outBuffer*, ZSTD_inBuffer*)
{
  return EncodeError(ZSTD_error_prefix_unknown);
}

unsigned long long ZSTD_getFrameContentSize(const void* src, size_t srcSize)
{
  if (!src || srcSize < kShimHeaderSize)
    return ZSTD_CONTENTSIZE_ERROR;

  uint32_t magic = 0;
  std::memcpy(&magic, src, sizeof(magic));
  if (magic != kShimMagic)
    return ZSTD_CONTENTSIZE_ERROR;

  uint64_t uncompressed_size = 0;
  std::memcpy(&uncompressed_size, static_cast<const uint8_t*>(src) + 4, sizeof(uncompressed_size));
  return static_cast<unsigned long long>(uncompressed_size);
}

size_t ZSTD_decompress(void* dst, size_t dstCapacity, const void* src, size_t compressedSize)
{
  if (!src || compressedSize < kShimHeaderSize)
    return EncodeError(ZSTD_error_srcSize_wrong);

  uint32_t magic = 0;
  std::memcpy(&magic, src, sizeof(magic));
  if (magic != kShimMagic)
    return EncodeError(ZSTD_error_prefix_unknown);

  uint64_t uncompressed_size = 0;
  std::memcpy(&uncompressed_size, static_cast<const uint8_t*>(src) + 4, sizeof(uncompressed_size));
  if (dstCapacity < uncompressed_size)
    return EncodeError(ZSTD_error_dstSize_tooSmall);

  if (uncompressed_size == 0)
    return 0;

  if (!dst)
    return EncodeError(ZSTD_error_GENERIC);

  uLongf dest_len = static_cast<uLongf>(dstCapacity);
  const int res = uncompress(static_cast<Bytef*>(dst), &dest_len,
                             static_cast<const Bytef*>(src) + kShimHeaderSize,
                             static_cast<uLong>(compressedSize - kShimHeaderSize));
  if (res == Z_BUF_ERROR)
    return EncodeError(ZSTD_error_dstSize_tooSmall);
  if (res != Z_OK)
    return EncodeError(ZSTD_error_corruption_detected);

  return static_cast<size_t>(dest_len);
}

size_t ZSTD_compressBound(size_t srcSize)
{
  return kShimHeaderSize + static_cast<size_t>(compressBound(static_cast<uLong>(srcSize)));
}

size_t ZSTD_compress(void* dst, size_t dstCapacity, const void* src, size_t srcSize, int compressionLevel)
{
  if (!dst || dstCapacity < kShimHeaderSize)
    return EncodeError(ZSTD_error_dstSize_tooSmall);

  const uint64_t uncompressed_size = static_cast<uint64_t>(srcSize);
  std::memcpy(dst, &kShimMagic, sizeof(kShimMagic));
  std::memcpy(static_cast<uint8_t*>(dst) + 4, &uncompressed_size, sizeof(uncompressed_size));

  const int zlib_level = (compressionLevel <= 0) ? Z_DEFAULT_COMPRESSION : std::clamp(compressionLevel, 1, 9);
  uLongf dest_len = static_cast<uLongf>(dstCapacity - kShimHeaderSize);
  const int res = compress2(static_cast<Bytef*>(dst) + kShimHeaderSize, &dest_len,
                            static_cast<const Bytef*>(src), static_cast<uLong>(srcSize), zlib_level);
  if (res == Z_BUF_ERROR)
    return EncodeError(ZSTD_error_dstSize_tooSmall);
  if (res != Z_OK)
    return EncodeError(ZSTD_error_GENERIC);

  return kShimHeaderSize + static_cast<size_t>(dest_len);
}

unsigned ZSTD_isError(size_t code)
{
  return code > static_cast<size_t>(-4096);
}

ZSTD_ErrorCode ZSTD_getErrorCode(size_t functionResult)
{
  if (!ZSTD_isError(functionResult))
    return ZSTD_error_no_error;
  return static_cast<ZSTD_ErrorCode>(-static_cast<ptrdiff_t>(functionResult));
}

const char* ZSTD_getErrorString(ZSTD_ErrorCode code)
{
  switch (code)
  {
    case ZSTD_error_no_error:
      return "No error detected";
    case ZSTD_error_prefix_unknown:
      return "Unknown frame descriptor";
    case ZSTD_error_corruption_detected:
      return "Data corruption detected";
    case ZSTD_error_dstSize_tooSmall:
      return "Destination buffer is too small";
    case ZSTD_error_srcSize_wrong:
      return "Src size is incorrect";
    case ZSTD_error_GENERIC:
    default:
      return "Error (generic)";
  }
}

} // extern "C"
