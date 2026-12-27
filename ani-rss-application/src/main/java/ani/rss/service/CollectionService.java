package ani.rss.service;

import ani.rss.cache.PersistCacheUtils;
import ani.rss.commons.FileUtils;
import ani.rss.commons.GsonStatic;
import ani.rss.download.qBittorrent;
import ani.rss.entity.Ani;
import ani.rss.entity.CollectionInfo;
import ani.rss.entity.Config;
import ani.rss.entity.Item;
import ani.rss.enums.StringEnum;
import ani.rss.enums.TorrentsTagEnum;
import ani.rss.util.basic.HttpReq;
import ani.rss.util.other.*;
import cn.hutool.core.codec.Base64;
import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.date.DateUtil;
import cn.hutool.core.io.FileUtil;
import cn.hutool.core.lang.Assert;
import cn.hutool.core.text.StrFormatter;
import cn.hutool.core.util.CharsetUtil;
import cn.hutool.core.util.ObjectUtil;
import cn.hutool.core.util.ReUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.http.HttpRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.File;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

@Slf4j
@Service
public class CollectionService {

    public static final String COLLECTION_TAG = "ANI-RSS合集下载";
    private static final Config CONFIG = ConfigUtil.CONFIG;
    private static volatile PersistCacheUtils pendingCache;

    private static synchronized PersistCacheUtils pendingCache() {
        if (pendingCache == null) {
            File file = new File(ConfigUtil.getConfigDir(), "cache/collection-ani-cache.json");
            pendingCache = PersistCacheUtils.getInstance(file);
        }
        return pendingCache;
    }

    public static void savePendingAni(String hash, Ani ani) {
        if (StrUtil.isBlank(hash) || ani == null) {
            return;
        }
        long expire = DateUtil.offsetHour(new Date(), 24).getTime();
        pendingCache().put(hash.toLowerCase(), GsonStatic.toJson(ani), expire);
    }

    public static Ani getPendingAni(String hash) {
        if (StrUtil.isBlank(hash)) {
            return null;
        }
        String json = pendingCache().get(hash.toLowerCase());
        return StrUtil.isBlank(json) ? null : GsonStatic.fromJson(json, Ani.class);
    }

    public static void removePendingAni(String hash) {
        if (StrUtil.isBlank(hash)) {
            return;
        }
        pendingCache().remove(hash.toLowerCase());
    }

    public static void resetPendingCacheForTest() {
        pendingCache = null;
    }

    /**
     * 开始下载合集
     *
     * @param collectionInfo 合集信息
     */
    public void startCollection(CollectionInfo collectionInfo) {
        Ani ani = collectionInfo.getAni();
        Assert.notNull(ani, "番剧信息不能为空");
        String title = ani.getTitle();
        String subgroup = StrUtil.blankToDefault(ani.getSubgroup(), "未知字幕组");
        String downloadPath = ani.getCustomDownloadPathTemplate();

        String name = StrFormatter.format("[{}] {} 第{}季", subgroup, title, ani.getSeason());
        List<String> tags = List.of(TorrentsTagEnum.ANI_RSS.getValue(), COLLECTION_TAG, subgroup);

        String torrent = collectionInfo.getTorrent();
        String torrentUrl = StrUtil.trim(collectionInfo.getTorrentUrl());
        if (StrUtil.isNotBlank(torrent)) {
            File tempFile = FileUtil.createTempFile();
            try {
                Base64.decodeToFile(torrent, tempFile);
                savePendingAni(TorrentMetadata.from(tempFile).getHash(), ani);
                download(name, tempFile, null, downloadPath, tags);
            } catch (Exception e) {
                throw new RuntimeException(e);
            } finally {
                FileUtil.del(tempFile);
            }
            return;
        }

        Assert.notBlank(torrentUrl, "请上传种子文件或提供种子/磁力链接");
        if (ReUtil.contains(StringEnum.MAGNET_REG, torrentUrl)) {
            String hash = ReUtil.get(StringEnum.MAGNET_REG, torrentUrl, 1).toLowerCase();
            savePendingAni(hash, ani);
            // 磁力链接先启动拉取元数据，收到元数据后停止，交由 RenameTask 逐文件重命名并启动
            download(name, null, torrentUrl, downloadPath, tags);
            return;
        }

        File tempFile = FileUtil.createTempFile();
        try {
            HttpReq.get(torrentUrl).then(res -> {
                HttpReq.assertStatus(res);
                FileUtil.writeFromStream(res.bodyStream(), tempFile, true);
            });
            savePendingAni(TorrentMetadata.from(tempFile).getHash(), ani);
            download(name, tempFile, null, downloadPath, tags);
        } catch (Exception e) {
            throw new RuntimeException(e);
        } finally {
            FileUtil.del(tempFile);
        }
    }

    /**
     * 合集预览
     *
     * @param collectionInfo 合集信息
     * @return 预览的条目列表
     */
    public List<Item> previewCollection(CollectionInfo collectionInfo) {
        List<Item> preview = preview(collectionInfo);
        return CollUtil.sort(new ArrayList<>(preview), Comparator.comparingDouble(it -> {
            Double episode = it.getEpisode();
            return ObjectUtil.defaultIfNull(episode, 0.0);
        }));
    }

    /**
     * 获取合集字幕组
     *
     * @param collectionInfo 合集信息
     * @return 字幕组名称
     */
    public String getCollectionSubgroup(CollectionInfo collectionInfo) {
        List<Item> items = previewCollection(collectionInfo);
        return ItemsUtil.getSubgroup(items);
    }

    /**
     * 下载
     *
     * @param name        任务名称
     * @param torrentFile 种子
     * @param savePath    保存位置
     * @param tags        标签
     */
    public void download(String name, File torrentFile, String savePath, List<String> tags) {
        download(name, torrentFile, null, savePath, tags);
    }

    public void download(String name, File torrentFile, String magnetUrl, String savePath, List<String> tags) {
        String download = CONFIG.getDownloadToolType();
        Assert.isTrue("qBittorrent".equals(download), "合集下载暂时只支持 qBittorrent");

        Assert.isTrue(TorrentUtil.login(), "下载器登录失败");

        Integer ratioLimit = CONFIG.getRatioLimit();
        Integer seedingTimeLimit = CONFIG.getSeedingTimeLimit();
        Integer inactiveSeedingTimeLimit = CONFIG.getInactiveSeedingTimeLimit();

        Long upLimit = CONFIG.getUpLimit() * 1024;
        Long dlLimit = CONFIG.getDlLimit() * 1024;

        Boolean qbUseDownloadPath = CONFIG.getQbUseDownloadPath();

        String qbContentLayout = CONFIG.getQbContentLayout();

        boolean isMagnet = StrUtil.isNotBlank(magnetUrl);
        HttpRequest req = qBittorrent.postApi("/api/v2/torrents/add")
                .form("addToTopOfQueue", false)
                .form("autoTMM", false)
                .form("category", TorrentsTagEnum.ANI_RSS.getValue())
                .form("contentLayout", qbContentLayout)
                .form("dlLimit", dlLimit)
                .form("firstLastPiecePrio", false)
                .form("paused", !isMagnet)
                .form("stopped", !isMagnet)
                .form("rename", name)
                .form("savepath", savePath)
                .form("sequentialDownload", false)
                .form("skip_checking", false)
                .form("stopCondition", isMagnet ? "MetadataReceived" : "None")
                .form("upLimit", upLimit)
                .form("useDownloadPath", qbUseDownloadPath)
                .form("tags", CollUtil.join(tags, ","))
                .form("ratioLimit", ratioLimit)
                .form("seedingTimeLimit", seedingTimeLimit)
                .form("inactiveSeedingTimeLimit", inactiveSeedingTimeLimit);
        if (isMagnet) {
            req.form("urls", magnetUrl);
        } else {
            req.form("torrents", torrentFile);
        }
        req.then(HttpReq::assertStatus);
    }

    public static boolean matchFile(Ani ani, String name) {
        if (name.startsWith("_____padding_file_")) {
            return false;
        }
        List<String> match = ani.getMatch() == null ? List.of() : ani.getMatch();
        List<String> exclude = ani.getExclude() == null ? List.of() : ani.getExclude();
        boolean globalExclude = Boolean.TRUE.equals(ani.getGlobalExclude());
        List<String> globalExcludeList = CONFIG.getExclude() == null ? List.of() : CONFIG.getExclude();

        Function<String, String> map = s -> {
            String subgroup = ReUtil.get(StringEnum.SUBGROUP_REG_STR, s, 1);
            if (StrUtil.isBlank(subgroup)) {
                return s;
            }
            if (subgroup.equals(ani.getSubgroup())) {
                return ReUtil.get(StringEnum.SUBGROUP_REG_STR, s, 2);
            }
            return "";
        };

        // 排除
        if (!exclude.isEmpty() && exclude.stream().map(map).filter(StrUtil::isNotBlank).anyMatch(s -> ReUtil.contains(s, name))) {
            return false;
        }
        // 匹配
        if (!match.isEmpty() && match.stream().map(map).filter(StrUtil::isNotBlank).anyMatch(s -> !ReUtil.contains(s, name))) {
            return false;
        }
        // 全局排除
        if (globalExclude) {
            return globalExcludeList.stream().map(map).filter(StrUtil::isNotBlank).noneMatch(s -> ReUtil.contains(s, name));
        }
        return true;
    }

    public static Item renameFileItem(Ani ani, String title, long length) {
        String extName = FileUtil.extName(title);
        if (!FileUtils.isVideoFormat(extName) && !FileUtils.isSubtitleFormat(extName)) {
            return null;
        }
        Item item = new Item()
                .setTitle(title)
                .setLength(length)
                .setFormatSize(FileUtils.formatSize(length, true))
                .setSubgroup(ani.getSubgroup());

        if (!Boolean.TRUE.equals(RenameUtil.rename(ani, item))) {
            return null;
        }
        String reName = item.getReName();
        if (StrUtil.isBlank(reName)) {
            return null;
        }
        if (FileUtils.isSubtitleFormat(extName)) {
            String lang = FileUtil.extName(FileUtil.mainName(title));
            if (StrUtil.isNotBlank(lang)) {
                reName += "." + lang;
            }
        }
        return item.setReName(reName + "." + extName);
    }

    /**
     * 预览
     *
     * @param collectionInfo 合集信息
     * @return 项目列表
     */
    public List<Item> preview(CollectionInfo collectionInfo) {
        String torrent = collectionInfo.getTorrent();
        String torrentUrl = StrUtil.trim(collectionInfo.getTorrentUrl());
        File tempFile = FileUtil.createTempFile();
        TorrentMetadata torrentFile;
        try {
            if (StrUtil.isNotBlank(torrent)) {
                Base64.decodeToFile(torrent, tempFile);
            } else if (StrUtil.isNotBlank(torrentUrl) && !ReUtil.contains(StringEnum.MAGNET_REG, torrentUrl)) {
                HttpReq.get(torrentUrl).then(res -> {
                    HttpReq.assertStatus(res);
                    FileUtil.writeFromStream(res.bodyStream(), tempFile, true);
                });
            } else {
                return List.of();
            }
            torrentFile = TorrentMetadata.from(tempFile);
        } catch (Exception e) {
            throw new RuntimeException(e);
        } finally {
            FileUtil.del(tempFile);
        }

        Ani ani = collectionInfo.getAni();
        long[] lengths = torrentFile.getLengths();
        AtomicInteger index = new AtomicInteger(0);

        return Arrays.stream(torrentFile.getFilenames())
                .map(name -> {
                    name = CharsetUtil.convert(name, "ISO-8859-1", CharsetUtil.UTF_8);
                    name = ReUtil.replaceAll(name, "[\\\\/]$", "");
                    name = name.replace("\\", "/");
                    return new Item().setTitle(name).setLength(lengths[index.getAndIncrement()]);
                })
                .filter(item -> matchFile(ani, item.getTitle()))
                .map(item -> renameFileItem(ani, item.getTitle(), item.getLength()))
                .filter(Objects::nonNull)
                .toList();
    }

}
