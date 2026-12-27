# 热点区域示意图数据

`regions.json` 使用 Natural Earth 5.1.1 的 1:10m 地图数据。根据 [Natural Earth 使用条款](https://www.naturalearthdata.com/about/terms-of-use/)，原始数据属于公共领域，可改编、分发和商用，无强制署名要求。可选署名为 “Made with Natural Earth.”。边界经过简化，仅供热点展示。数据源及本次处理不代表任何机构对边界的认可。

## 原始图层

[官网 1:10m 文化地理图层页面](https://www.naturalearthdata.com/downloads/10m-cultural-vectors/) 提供以下压缩包。

| 文件 | 用途 | SHA-256 |
| --- | --- | --- |
| [Admin 0 Countries China POV](https://naturalearth.s3.amazonaws.com/10m_cultural/ne_10m_admin_0_countries_chn.zip) | 世界各地区主轮廓 | 16e7589083527d01208b9f645fc8643c767170258e9d13b59d37bc5a1f6a8758 |
| [Admin 0 Countries](https://naturalearth.s3.amazonaws.com/10m_cultural/ne_10m_admin_0_countries.zip) | 对应词表中分别使用的 rs 与 xk | ce1ac7036499a0edd641fbc093cd209a98f96a49d2eca8480aaacad35138a7f6 |
| [Admin 1 States and Provinces](https://naturalearth.s3.amazonaws.com/10m_cultural/ne_10m_admin_1_states_provinces.zip) | 省级轮廓 | efc59726337323058f9446210adc96673179cd344e053666ee3d28cb58ba2b05 |

## 生成和校验

- 轮廓 ID 与热点后端 `service/src/main/resources/places.tsv` 对齐。生成时使用 Python 3.14.2、Shapely 2.2.0、GEOS 3.14.1、PyShp 3.2.0 和 NumPy 2.5.5。离线处理脚本未随包分发，运行时直接读取 `regions.json`。
- 国家和地区主要通过 ISO_A2_EH 对齐。按 China POV 主轮廓合并港澳，台湾已在该轮廓内。澳大利亚的多条同代码记录合并。对具有单独 ID 的 rs 和 xk，仅使用默认图层对应的两个轮廓。处理一处埃及原始环自交。
- 省级层按名称对齐，香港、澳门和台湾各合并至其省级 ID，合并西沙和海南图形。对国家层与省级层的陆地差异，将大于 0.001 平方度的七处图形分配给共享边界最长的相邻省级面，结果均为西藏。不同层级分开简化，叠加时局部海岸及边界存在细微差异。
- 按同一级行政区共享边界统一进行 Visvalingam–Whyatt 简化。国家层容差约 0.14°，省级约 0.02°。澳门附近局部放大后简化再恢复原始坐标，以保留小区域形状。小国及微型岛屿适当保留精度，部分极小岛屿省略。大部分国际和省级轮廓分别取 2、3 位小数。梵蒂冈保留 5 位小数及意大利对应的孔洞。
- JSON 从地区 ID 映射到闭环数组。每点按 WGS84 经度、纬度排序，单位为度，绘制时使用 evenodd 填充。178 个国家和地区与 34 个省级区域共 212 项、39139 个点。导出后校验坐标范围、闭环、相邻经度跨度小于 180°、同级面有效性以及同级共享边界拓扑。
- 结果文件为 604393 字节，SHA-256 为 `ee0e331684c447c9ab69eb58dcfc1c547c025978ae831317669fa4317048bf21`。
