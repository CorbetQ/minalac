# Châtelet – Les Halles · Carte souterraine dans Minecraft

[Ouvrir la vue d’ensemble](vue-ensemble-chatelet.png) · [Voir séparément les quatre hauteurs](plan-souterrain-chatelet.png) · [Comparer la gare RER avec les emprises cartographiées](comparaison-rer-chatelet.png) · [Voir la capture originale de Xaero sur la ligne 14](capture-xaero-metro14.png)

![Vue du dessus des souterrains de Châtelet – Les Halles](vue-ensemble-chatelet.png)

Les prises de vue du 2 décembre 2026 proviennent de Xaero’s World Map 1.47.2, en mode cavernes par couches, dans un monde généré avec Minalac Fabric 0.4.0 pour Minecraft Java 26.1.2. Les quatre cartes partagent le même cadrage. Le nord est en haut et un bloc horizontal représente un mètre. Les coordonnées Y sont les hauteurs de lecture de Xaero dans le jeu. Les numéros d’étage du pôle voyageurs suivent une autre convention.

| Plafond de lecture | Profondeur du scan | Repères visibles |
| --- | --- | --- |
| Y 18 | 4 blocs | Quais de la ligne 14 à Châtelet |
| Y 25 | 5 blocs | Ligne 4 à Châtelet |
| Y 29 | 5 blocs | Ligne 4 à Les Halles, passage des Verrières, lignes 1 et 11 à Châtelet |
| Y 33 | 6 blocs | Secteur des voies RER, ligne 7 à Châtelet |

## Ce que montre la gare RER

La salle d’échanges occupe le niveau −4 de la gare réelle et les quatre îlots de quai se trouvent au −5. Le comparatif place chaque vue du jeu et son emprise de référence côte à côte. La croix désigne le même point à l’intérieur de la salle sur les deux premières images. [Coupe publiée par la Ville de Paris, le STIF et la RATP, page 2](https://cdn.paris.fr/paris/2020/02/26/276c81f06538fe44a6b4a3cb2e0dad75.pdf#page=2) · [Plan des correspondances publié par l’équipe du RER A](https://malignea.fr/nouvel-acces-direct-a-gare-de-chatelet/)

![Comparaison des souterrains Minecraft avec la salle et les quatre quais du RER relevés dans OpenStreetMap](comparaison-rer-chatelet.png)

Dans la sauvegarde, le point de contrôle X −6, Z −62 est plein à la hauteur de la salle. À Y 27, hauteur des pieds où la mesure est la plus élevée, 1 081 des 7 287 colonnes d’un mètre carré de l’emprise cartographiée ont un sol, deux blocs libres et un plafond dans les seize mètres. Cela représente 14,8 % de l’emprise à cette hauteur. Certaines colonnes appartiennent à des couloirs distincts. La génération reproduit des tubes ferroviaires, mais la grande salle et les quatre quais continus restent incomplets.

## Explorer le même monde

[Télécharger le monde, arrivée sur le quai M14](monde-chatelet-quai-m14.zip) · [Voir la capture en jeu à l’ouverture](quai-m14-en-jeu.png)

Décompressez l’archive et placez le dossier contenant `level.dat` dans `.minecraft/saves`. À la première ouverture solo sous Minecraft Java 26.1.2, le personnage arrive en créatif sur le quai de Châtelet M14, en X −98,5, Y 16, Z 85,5. Cette arrivée a été vérifiée avec un autre profil. Les fichiers de région sont identiques à ceux utilisés pour les cartes.

## Lecture des fichiers

L’[archive des quatre couches](couches-xaero-chatelet.zip) contient les exports du mod à un pixel par bloc, sans annotations, après exclusion des pixels extérieurs. Le noir signale une colonne sans sol souterrain couvert retenu dans la tranche. Le contrôle utilise les hauteurs enregistrées par Xaero, les blocs de la sauvegarde et le modèle numérique de terrain IGN. Il exige un sol, deux blocs libres et une couverture opaque sous le niveau du terrain ou à ce niveau. Il peut aussi masquer des escaliers, des équipements et des ouvrages bas. Les trois planches relèvent la luminosité pour la lecture. Les quatre PNG de l’archive conservent les couleurs de Xaero sur les pixels retenus.

Les exports individuels font 448 × 736 pixels et commencent en X −224, Z −288, avec X croissant vers l’est et Z vers le sud. L’origine du monde se trouve à 48,86045° N, 2,34715° E. Le plan des quatre hauteurs utilise un cadrage de 320 × 714 mètres sur ces mêmes pixels. La vue d’ensemble réunit les quatre tranches. À chaque position, elle conserve le pixel souterrain de plus forte luminance. Le comparatif couvre 190 × 305 mètres.

Le fichier de repères de l’archive indique des positions de pieds contrôlées dans la sauvegarde, notamment sur le quai M14 et sur les bords des tubes A, B et D. Le GeoJSON joint décrit les emprises et axes de référence en longitude et latitude. Données géographiques © les contributeurs d’OpenStreetMap, sous ODbL 1.0. [Salle d’échanges](https://www.openstreetmap.org/relation/13878511) · [Gare et quais](https://www.openstreetmap.org/relation/214475) · [Attribution et licence](https://www.openstreetmap.org/copyright)

[Modèle numérique de terrain LiDAR HD de l’IGN](https://geoservices.ign.fr/lidarhd) · [Mod utilisé pour les captures](https://modrinth.com/mod/xaeros-world-map/version/ZpUBkoFm) · [Version du générateur](https://github.com/CorbetQ/minalac/tree/9baaab9bfe2b5efaeae3054bbf11fa651ed38b1b) · [Empreintes SHA-256](SHA256SUMS.txt)
