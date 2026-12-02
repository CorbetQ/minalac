# Minecraft® à la carte

[![GitHub Logo](/images/logo.png)](http://ign.fr/minecraft)

Generate sandbox games compatible maps with geo data from IGN (Institut national de l'information géographique et forestière).
[ign.fr/minecraft](http://ign.fr/minecraft)

## Mod Fabric pour Minecraft Java 26.1.2

[Télécharger Fabric 0.4.0, les mondes jouables et le carnet de captures](https://github.com/CorbetQ/minalac/releases/tag/fabric-v0.4.0) · [Avrillé et échangeur de la Maine, version 0.3.0](https://github.com/CorbetQ/minalac/releases/tag/fabric-v0.3.0) · [Angers-centre, version 0.2.0](https://github.com/CorbetQ/minalac/releases/tag/fabric-v0.2.0)

![À Paris, accès en surface, escalier, couloir, quai et tunnel de Poissonnière comparés aux photographies et à la version précédente](https://raw.githubusercontent.com/CorbetQ/minalac/telechargements/fabric-v0.4.0/paris-avant-apres.jpg)

Minalac reconstruit un quartier directement dans le monde Minecraft. Dans les zones couvertes, le mod croise les tracés OpenStreetMap, le relief et les hauteurs LiDAR HD de l’IGN, l’orthophoto et les contours d’eau de la BD TOPO. Une photo Wikimedia Commons associée à un édifice ou un pont peut préciser le choix des matériaux. Le rapport d’Angers donne les mesures obtenues sur les sauvegardes. [Audit du générateur](fabric/audit/ANGERS.md)

### Installer et générer

1. Lance Minecraft Java **26.1.2** avec **Java 25** et **Fabric Loader 0.19.3** ou compatible.
2. Place le JAR de Minalac et le JAR de Fabric API dans le dossier `mods`. [Version de Fabric API testée](https://modrinth.com/mod/fabric-api/version/0.145.4%2B26.1.2)
3. Ouvre un monde plat en Créatif, commandes activées. En multijoueur, installe les deux JAR sur le serveur et utilise un compte opérateur. L’import remplace les blocs dans le carré choisi autour de ta position X/Z.
4. Pour le centre d’Angers, lance `/minalac importer 47.47152 -0.55665 256`. Pour Saint-Laud, utilise un autre monde ou une autre position et lance `/minalac importer 47.4646 -0.5567 144`.
5. Suis la construction avec `/minalac statut`. Le rayon accepté va de 32 à 256 mètres, soit un côté de 65 à 513 blocs. Le nord correspond à −Z. Le chat indique la hauteur du sol central et les sources disponibles.

La commande `/minalac demo` fonctionne hors ligne. L’import géographique demande une connexion Internet. La palette régionale est automatique et peut être choisie à la fin de la commande, par exemple `/minalac demo bretagne`. La touche Tab affiche les choix.

### Parcourir les gares, tramways et métros

Les mondes de la version 0.4.0 s’ouvrent directement dans Minecraft Java 26.1.2. Décompresse l’archive choisie et place le dossier contenant `level.dat` dans `.minecraft/saves`. Le mod et Fabric API servent à générer ou à prolonger le quartier. [Mondes, photos et parcours vérifiés](https://github.com/CorbetQ/minalac/releases/tag/fabric-v0.4.0)

- **Angers Saint-Laud et Les Gares.** Entre depuis le parvis pour rejoindre le hall et le quai A. Le passage souterrain dessert les quais B/C et D/E. La sortie haute rejoint l’arrêt de tram. Pour générer la même emprise, utilise `/minalac importer 47.46460 -0.55670 192`.
- **Paris, ligne 7.** À Poissonnière, trois entrées publiques desservent les deux quais. Le monde à deux stations suit les voies jusqu’à Cadet. L’accès de la rue Cadet dessert les deux quais, et le tympan nord-est reprend le décor tricolore visible sur les photographies. Pose un wagonnet sur une voie, monte dedans et donne-lui une impulsion vers la station suivante. Les rails de propulsion entretiennent le mouvement.
- **Autres villes.** Cherche un arrêt par son nom et sa commune, par exemple `/minalac station Vieux-Port Marseille`. Clique sur un résultat de l’index IGN pour préparer l’import. Pour continuer une ligne depuis un secteur déjà généré, place-toi dans ce secteur et lance `/minalac prolonger ouest`, ou choisis `nord`, `sud` ou `est`. Le mod aligne les centres et les altitudes, et vérifie que le secteur voisin est libre d’autres imports enregistrés. La génération remplace les blocs du nouveau secteur.

En surface, les voies, quais, abris et bâtiments voyageurs suivent les objets cartographiés. Les arrêts équipés peuvent recevoir des panneaux de destination, des bancs, des marquises et une bande d’éveil. Le générateur utilise les profils ferroviaires de la BD TOPO lorsque leur tracé correspond au tramway. Aux Gares, une observation sur orthophoto situe aussi la verrière est, avec une précision d’environ un mètre. En souterrain, les axes de voie, quais, entrées et passages renseignés par OpenStreetMap guident la construction. Lorsque les relevés manquent, le mod estime les profondeurs, les raccordements piétons et les matériaux. La cartographie et les trajets validés varient selon le lieu.

### Détails de génération

- Le terrain et les sommets du bâti sont échantillonnés sur la même grille, à environ un mètre par bloc. Les hauteurs LiDAR distinguent nef, tours, pans de toiture et auvents. En cas de couverture insuffisante, le mod s’appuie sur les hauteurs, étages et formes OSM puis sur la palette locale, dont celles du Val de Loire, du Pays basque, de Bourgogne et du Jura.
- L’orthophoto guide les teintes des couvertures, chaussées et sols. Une photographie extérieure identifiée via OSM ou Wikidata affine les teintes des façades et de la maçonnerie. Les matériaux explicitement cartographiés ont priorité. La position des fenêtres et le dessin des portes restent estimés.
- Les berges et les îles suivent les polygones hydrographiques. Les quais de gare, tabliers, chaussées, traversées piétonnes et trottoirs suivent les objets disponibles dans OSM. Les voies électrifiées reçoivent ballast, traverses et supports de caténaire. Pour les tunnels routiers, le mod utilise le profil altimétrique de la BD TOPO lorsqu’il est disponible. Ailleurs, il estime la profondeur à partir des entrées et du relief. Le revêtement intérieur est interprété.
- Les jardins, places, parkings et talus se différencient au sol. La classification LiDAR et les hauteurs de sursol guident la canopée. Le générateur réserve les chaussées, les rails et les quais avant de placer la végétation.
- Chaque import réel achevé écrit une fiche JSON dans `minalac/imports/` du monde, avec le repère géographique, l’échelle verticale, la couverture effective des rasters, les sources et les crédits photographiques. La date consignée est celle de récupération. Les sources peuvent correspondre à différentes campagnes.

Hors couverture du MNT LiDAR, le relief utilise le RGE ALTI® puis Terrain Tiles. Les détails d’un ouvrage souterrain, d’une façade ou d’un cours d’eau dépendent des relevés disponibles. [LiDAR HD](https://geoservices.ign.fr/lidarhd) · [BD ORTHO®](https://geoservices.ign.fr/bdortho) · [BD TOPO®](https://geoservices.ign.fr/bdtopo) · [RGE ALTI®](https://geoservices.ign.fr/rgealti) · [OpenStreetMap](https://www.openstreetmap.org/copyright) · [Terrain Tiles](https://registry.opendata.aws/terrain-tiles/)

### Ouvrages routiers complexes dans la version 0.3.0

Dans la couverture IGN, le générateur rapproche les axes OSM des tronçons routiers en trois dimensions de la BD TOPO. Il tient compte du sens de circulation, de la direction, de la position au-dessus ou au-dessous du sol et de la proximité. L’altitude de la chaussée sous un ouvrage peut ainsi être différente de la surface mesurée par le LiDAR. Les identifiants des tronçons retenus et les sources des observations photographiques sont enregistrés dans la fiche d’import du monde.

Deux commandes permettent de reprendre les secteurs testés autour d’Angers. Utilise deux mondes créatifs ou des emplacements distincts.

- Tête ouest de la tranchée couverte d’Avrillé, avec approche à l’air libre et deux tubes. `/minalac importer 47.49062 -0.59120 160`
- Viaduc de la Maine et bretelle de l’échangeur de la sortie 15. `/minalac importer 47.49110 -0.54225 160`

Les profils de tunnels, les raccordements, les tabliers et les marquages s’appliquent aux ouvrages compatibles. À ces deux endroits, un relevé complémentaire tiré des photos et de l’orthophoto précise le séparateur, le portique, ainsi que l’aspect et les portées du viaduc. Les hauteurs du mobilier et le dessin des panneaux sont interprétés à l’échelle des blocs. [Observations géolocalisées](fabric/src/main/resources/minalac/road-observations.geojson) · [Dossier technique du viaduc, p. 31–32](https://www.infociments.fr/sites/default/files/article/fichier/CM-OA-2007_0.pdf#page=31)

### Compiler le mod ou lancer les tests

Avec Java 25, depuis la racine du dépôt.

```sh
./fabric/gradlew -p fabric build
./fabric/gradlew -p fabric runGameTest
```

Le JAR installable se trouve dans `fabric/build/libs/`.

## Project Support

Part of the developments concerning Minecraft® à la carte is funded and supported by the French Education Ministry, through the "Programme d'investissements d'avenir" (PIA).

[![Ministère de l'Éducation nationale](/images/men.jpg)](https://www.education.gouv.fr/)
[![Edutheque](/images/edutheque.png)](https://www.edutheque.fr/)
[![PIA](/images/investirlavenir.png)](https://www.gouvernement.fr/le-programme-d-investissements-d-avenir)

## Getting Started

These instructions will get you a copy of the project up and running on your local machine for development and testing purposes.

### Prerequisites

A system with Ubuntu 16.04 or Debian 9 or equivalent

### Installing

Install the following packages :
```
apt-get install libgeos-dev libproj-dev libsqlite3-mod-spatialite xvfb software-properties-common
```

Add the following repository (or newer):
```
add apt-repository ppa:beineri/opt/qt-5.10.1-trusty
```

Install QT510 (or newer) :
```
apt-get install qt510-meta-full
```

If your version isn't QT510 (replace {VERSION}):
```
ln -s /opt/qt{VERSION} /opt/qt510
```
```
cp /opt/qt510/bin/qt{VERSION}-env.sh /opt/qt510/bin/qt510-env.sh
```

Do a 755 chmod on the following executables :
```
chmod 755 sources/minetest_mapper/minetest_mapper
chmod 755 sources/minetest_engine/mcconvert
chmod 755 sources/minecraft_mapper/minutor
chmod 755 sources/minecraft_mapper/launch_mapping.sh
```

### Engine compilation

Please refer to "documentation_minalac_public.pdf" (from page 3) for detailed pictures.
You'll also need to specify a Geoportail API key, with access to layers, in config.properties.

### Launching engine

Copy the entire "sources" directory into a new directory named "minalac_engine".
Create file "logging.properties.1" and populate it with :
```
handlers= java.util.logging.FileHandler
java.util.logging.ConsoleHandler.level = SEVERE
java.util.logging.FileHandler.level = INFO
java.util.logging.FileHandler.pattern = 1.xml
```

Create an empty directory with the name "1".

For the engine to run properly, you should have the following file tree :
```
./1/ (empty directory)
./minalac_engine/logging.properties.1
./minalac_engine/sources/*
./minalac_engine/sources/minecraft_mapper/*
./minalac_engine/sources/minetest_mapper/*
./minalac_engine/sources/minetest_engine/*
./minalac_engine/sources/resources/*
./minalac_engine/sources/target/*
./minalac_engine/sources/lib/*
./minalac_engine/sources/config.properties
./minalac_engine/sources/logging.properties
```

The following command launches the engine (from "minalac_engine" folder) :
```
java -jar -Xmx5g -Djava.util.logging.config.file=logging.properties.1 ./sources/target/minecraftmap-0.0.1-SNAPSHOT.jar {plainUnderground} {noBorder} {snow} "../1/minecraft_alac" "{mapName}" 6.33488 45.764334 ./sources/resources/ {format} {ratio} {altitudeRatio} {mapsize} {orientation} {themes} {snowMinHeight} {snowMaxHeight}
```
* Underground: replace by "--plainUnderground" for no underground (nothing otherwise)
* Noborder: replace by "--noborder" for no map border (nothing otherwise)
* Snow: replace by "--snow" for snow map (nothing otherwise)
* Mapname: replace by your map name (will be showed ingame)
* Format: map format, choose between:
    * minecraft
    * bedrock
    * edu
    * minetest
* Ratio: ratio x & y axis, from 1 to 2 with 0.1 step
* Altitude ratio: z axis exaggeration, 1 to 5, to be used in relief mode
* Map size: km size multiplied by 2 (put 5 for 2.5km)
* Orientation: Angle between -90 and 90 degrees
* Themes: Separated by commas
    * 1: altitude (mandatory)
    * 2: hydrography
    * 3: land use
    * 4: roads
    * 5: buildings
    * 6: building traces
    * 7: hypsometric layer (only in relief mode)
* Snow min height: Only if snow is activated. Minimum height of snow (between 0 and 5 meters).
* Snow max height: Only if snow is activated. Maximum height of snow (between 1 and 5 meters).

Beware : You need to be within the minimum and maximum values of each attribute, otherwise the generation won't start.

## License
This project is licensed under GPLv3.

## Contact and help
For any questions about this project, please write us at **minecraft[at]ign.fr**
