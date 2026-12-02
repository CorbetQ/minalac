# Angers dans Minecraft · Audit de génération

**Minalac Fabric 0.2.0 pour Minecraft Java 26.1.2 · 2 décembre 2026**

Au pont de Verdun, la Maine passe de **5 à 108 mètres d’eau** sur la coupe testée. À Saint-Maurice, la nef et les flèches ont désormais des hauteurs distinctes. Sur 2 262 colonnes intérieures de la cathédrale, la surface du monde s’écarte du modèle de surface IGN de **0,3 bloc en médiane**, contre **38,9** auparavant.

## Ce qui a été comparé

L’audit porte sur toute la chaîne de génération du **mod Fabric**, de l’acquisition des données à la sauvegarde et à l’ouverture dans le client Minecraft. La version de référence est la 0.1.0, commit `0de3a08`. Le moteur historique dans `sources/` possède déjà son propre importeur photo. Les améliorations décrites ici sont intégrées à la commande en jeu `/minalac importer`.

| Secteur généré | Centre WGS84 (latitude, longitude) | Rayon | Étendue dans le jeu |
| --- | --- | ---: | ---: |
| Centre historique, Saint-Maurice et pont de Verdun | 47.47152, −0.55665 | 256 m | 513 × 513 blocs |
| Gare Saint-Laud et faisceau ferroviaire | 47.46460, −0.55670 | 144 m | 289 × 289 blocs |

Dans les deux sauvegardes, le centre se trouve en X 0, Z 0, sol Y 36. Les surfaces sont échantillonnées sur une grille locale d’environ un mètre par bloc, l’est vers +X, le sud vers +Z. L’échelle verticale vaut un bloc par mètre. Les captures des deux versions utilisent les mêmes positions de caméra, points visés, champs de vision et dimensions d’image.

## Mesures sur les blocs enregistrés

| Contrôle | Échantillon | Fabric 0.1.0 | Fabric 0.2.0 |
| --- | --- | ---: | ---: |
| Largeur en eau en aval du pont | Profil parallèle au tablier, décalé de 12 m | 5 m | **108 m** |
| Écart absolu vertical du tablier au MNS IGN, médiane | 73 colonnes dans l’axe, portée centrale | 2,3 blocs | **0,2 bloc** |
| Même écart, 90ᵉ percentile | 73 colonnes | 3,3 blocs | **0,4 bloc** |
| Écart absolu vertical de Saint-Maurice au MNS IGN, médiane | 2 262 colonnes intérieures du contour OSM | 38,9 blocs | **0,3 bloc** |
| Même écart, 90ᵉ percentile | 2 262 colonnes | 46,5 blocs | **0,7 bloc** |
| Part de l’emprise de Saint-Maurice à 10 blocs ou moins de son point le plus haut | 3 074 colonnes, bord compris | 87,9 % | **0,8 %** |

Le contrôle lit les régions Anvil des sauvegardes. Pour la cathédrale, il écarte une bordure de deux blocs avant de comparer la plus haute cellule occupée au **MNS**, le modèle numérique de surface de l’IGN. Pour le pont, il garde les 70 % centraux de la portée. L’altitude de référence est convertie avec le sol central du monde et le MNT du centre, 32,94 m sur la grille de 513 × 513. La coupe d’eau compte la présence d’eau à des échantillons espacés d’un mètre. Le contour BD TOPO coupe l’axe voisin du pont sur 108,13 m.

Ces écarts mesurent la fidélité de la conversion d’une campagne IGN en blocs. Le MNS de contrôle et les hauteurs utilisées par le générateur proviennent de la même campagne. Une précision absolue sur le terrain, ou la fidélité d’une façade vue depuis la rue, demanderait des observations indépendantes. Les deux secteurs d’Angers sont les seuls évalués ici en jeu.

Une référence patrimoniale indique **74,35 m pour la flèche nord et 70 m pour la flèche sud**. Dans la sauvegarde, les deux sommets distincts atteignent Y 119 en X 106, Z 68, et Y 115 en X 94, Z 81. Rapportés au MNT local sous chaque sommet, cela donne environ **72 m et 68 m**. La grille d’un mètre conserve leur asymétrie, avec environ deux mètres de différence par rapport aux hauteurs publiées. Le point d’origine des mesures patrimoniales peut différer du terrain sous la flèche. [Notice de l’Abbaye de Saint-Maurice](https://www.abbaye-stmaurice.ch/fr/lieux/cathedrale-saint-maurice-angers-576) · [Inventaire du patrimoine d’Angers](https://www.angers.fr/ressources_opendata/merimee/IA49000779.html)

## Diagnostic et corrections

| Élément | Défaut observé ou limite initiale | Modification et résultat |
| --- | --- | --- |
| Relief | Le terrain échantillonné à intervalles d’environ 16 m effaçait des ruptures de pente. Un point de départ très bas pouvait comprimer le relief. | Le mod lit le MNT LiDAR HD sur la grille des blocs. Il déplace d’abord l’origine verticale pour conserver le dénivelé. Une compression nécessaire est signalée dans le chat et la fiche d’import. |
| Eau et berges | Pour la Maine, la réponse OSM ne contenait que 8 des 24 chemins de la relation hydrographique. Le rendu revenait à un axe de 5 m de large. | Les surfaces BD TOPO fournissent les rives et les îles. Le générateur nivelle les plans d’eau et contient l’eau en berge. En l’absence de surfaces IGN, il tente de compléter jusqu’à deux relations OSM par import. |
| Bâtiments et monuments | Une hauteur maximale unique était étendue à la cathédrale. Certaines façades diagonales perdaient leurs fenêtres. | Les toits suivent les hauteurs du sursol par colonne. Les parties OSM, les cours et les ruptures entre tours et nef sont traitées séparément. La trame des ouvertures suit la distance le long de la façade. Les objets bâtis isolés et suffisamment étendus que repère le LiDAR peuvent compléter les empreintes OSM. |
| Toitures et façades | Les îlots partageaient des teintes procédurales, même lorsqu’une photo ou une mesure locale existait. | Les attributs OSM de matériau et de couleur sont prioritaires. À défaut, l’orthophoto guide les toits. Une photo extérieure identifiée peut teinter les façades, encadrements et maçonneries. Les teintes sont ramenées à des matériaux Minecraft. Le Val de Loire a une palette de repli dédiée. Les palettes du Pays basque, de Bourgogne et du Jura distinguent aussi les charpentes, pierres et toitures de ces régions. |
| Routes, trottoirs, places | Les axes pouvaient ignorer les surfaces piétonnes réelles. Des revêtements et traversées étaient peu lisibles. | Le mod reconnaît les polygones de voirie, les surfaces déclarées, les trottoirs latéraux en demi-dalles, les passages piétons cartographiés et les lampadaires. L’orthophoto aide à distinguer les revêtements quand leurs couleurs sont exploitables. |
| Ponts, viaducs et tunnels | Les tabliers reposaient sur une hauteur type. Les garde-corps diagonaux pouvaient présenter des ruptures. | Le profil du tablier est ajusté aux hauteurs LiDAR par des coupes transversales. Le contour de l’ouvrage guide sa largeur. Les garde-corps sont raccordés et les piles descendent jusqu’au fond généré. La couche OSM pilote les croisements et le creusement des tunnels. |
| Gare et voies ferrées | La géométrie des quais et des abris était peu reconnaissable. | Les emprises de quai, bordures et bandes tactiles cartographiées, ainsi que les auvents ouverts, sont reconstruits. Les voies ont ballast, traverses et supports de caténaire. Dans une fenêtre du faisceau de Saint-Laud, 209 marches artificielles entre 1 837 paires de cellules voisines passent à zéro après stabilisation des arrondis près de l’altitude médiane du terrain ferroviaire. Le test conserve une pente réelle de 3 %. |
| Sols et végétation | Des surfaces minérales étaient engazonnées. Une première version du nouveau traitement LiDAR plaçait du feuillage sur le ballast à Saint-Laud. | Les polygones OSM et la couleur aérienne distinguent jardins, places, parkings et sols ferroviaires. Les hauteurs et classes LiDAR donnent la canopée. Le masque final exclut l’eau, les bâtiments et les couloirs de transport. Les zones libres d’un terrain ferroviaire demandent aussi un signal végétal sur l’orthophoto. |
| Exploitation et traçabilité | La sauvegarde seule ne conservait pas le repère ni le détail des sources. | Après chaque import réel achevé, le mod écrit une fiche JSON dans `minalac/imports/` du monde, avec date de récupération, centre WGS84, origine Minecraft, échelle, couverture des observations et crédits. Les deux mondes de l’audit contiennent un `LIRE-MOI.txt` avec leur repère et leurs crédits. |

## Quelle information vient des images

Dans le **centre historique**, on dispose d’une hauteur de sursol exploitable pour **263 150 des 263 169 colonnes**. Sur les **670 emprises de bâtiment ou parties** rencontrées par l’import géographique, 594 ont fourni une teinte de toit exploitable. L’orthophoto a également fourni un échantillon de couleur pour 454 objets de voirie ou de transport. Ces nombres décrivent la disponibilité des observations. Un matériau déjà renseigné dans OSM garde la priorité.

Six photos Commons liées aux objets par OSM ou Wikidata ont été retenues pour le centre, cinq pour des édifices et une pour le pont de Verdun. Quatre de ces édifices étaient dépourvus de teinte ou de matériau de façade déclaré. À **Saint-Laud**, les formes et les matériaux reposent sur le LiDAR, l’orthophoto et les attributs OSM. Aucune photo de terrain n’a été retenue sur cette emprise. Deux arbres entre les voies, visibles sur la capture de près, correspondent à des retours LiDAR de 12,9 et 13,1 m et à des pixels verts sur l’orthophoto.

Le générateur limite la recherche à six objets représentatifs par import. Il utilise un échantillon de couleur d’images extérieures, avec filtrage des tons de ciel et de végétation. L’exposition, les ombres, les travaux et les différences de date entre les jeux de données peuvent donc influencer la palette. Le dessin précis d’une rosace, des vitrines ou des sculptures et la distribution intérieure demeurent des interprétations. La photogrammétrie multivue serait nécessaire pour reconstituer ces détails depuis des photographies orientées.

## Contrôles d’exécution

Les **12 tests unitaires** et **7 tests sur serveur Fabric** ont réussi. Ils couvrent notamment les coordonnées, le décodage des rasters, les pixels manquants, les îles, les crédits, la conservation de deux sommets distincts, un auvent ouvert, les garde-corps et la bande tactile d’un quai. Un test dédié simule un faux retour de végétation sur 45 rails consécutifs et contrôle que le feuillage à huit mètres du rail reste présent.

Les deux imports réels ont été exécutés via la commande publique. Dans cet environnement de test, téléchargement et préparation compris, la construction a pris **environ 2 min 42 s pour le centre** et **53 s pour la gare**. Le calcul du plan se fait hors du thread du serveur. L’écriture est découpée par chunk avec un budget de 8 192 cellules et une cible de 8 ms par tick. Les temps dépendent du serveur, des chunks existants et des services géographiques. Un troisième import réel de 65 × 65 blocs a servi à vérifier la création du fichier de provenance.

Le rayon maximal de 256 m donne un quartier par import. Les deux mondes fournis couvrent deux secteurs distincts. La profondeur de la Maine, les voûtes, les intérieurs de tunnels, la position exacte des piles et les distances entre supports de caténaire restent estimées. Les rails suivent les formes possibles dans Minecraft. Une nouvelle exécution peut refléter une mise à jour des données sources. Il s’agit d’une reconstruction géoréférencée à la date d’import, avec mise à jour à la demande.

## Reproduire les mesures

Avec un monde neuf pour chaque secteur et un point de commande en X 0, Y 37, Z 0, lancer respectivement les commandes ci-dessous. Le premier import remplace un carré de 513 blocs de côté autour du point de commande.

```text
/minalac importer 47.47152 -0.55665 256
/minalac importer 47.4646 -0.5567 144
```

Le script de contrôle lit la sauvegarde du **centre** et produit du JSON. Indiquer le chemin du dossier extrait qui contient `level.dat`. Les fichiers de référence distribués dans le dossier `references` permettent de répéter le contrôle hors ligne. Avec `--download`, le script récupère les références manquantes aux mêmes adresses. L’option `--help` décrit les paramètres pour un monde où l’origine a été déplacée.

```sh
python3 -m pip install nbtlib numpy pillow
python3 fabric/audit/mesurer_angers.py --world /chemin/Angers-Centre \
  --osm references/osm.xml --mns references/MNS.bil --mnt references/MNT.bil
```

## Sources et crédits

- Cartographie © les contributeurs d’OpenStreetMap, ODbL 1.0. [Attribution et licence](https://www.openstreetmap.org/copyright)
- IGN, Géoplateforme, jeux de données publics sous Licence Ouverte. [LiDAR HD](https://geoservices.ign.fr/lidarhd) · [BD ORTHO®](https://geoservices.ign.fr/bdortho) · [BD TOPO®](https://geoservices.ign.fr/bdtopo) · [Conditions de réutilisation](https://geoservices.ign.fr/cgu-licences)
- Denis Pithon, *Angers cathedrale.jpg*, CC BY-SA 3.0. [Photo](https://commons.wikimedia.org/wiki/File:Angers_cathedrale.jpg)
- Mbzt, *F0999 Angers pont Verdun rwk.jpg*, CC BY-SA 4.0. [Photo](https://commons.wikimedia.org/wiki/File:F0999_Angers_pont_Verdun_rwk.jpg)
- Pymouss, *Angers Oisellerie.jpg*, CC BY-SA 3.0. [Photo](https://commons.wikimedia.org/wiki/File:Angers_Oisellerie.jpg)
- Chabe01, *Auberge Tête Noire Angers 2.jpg*, CC BY-SA 4.0. [Photo](https://commons.wikimedia.org/wiki/File:Auberge_T%C3%AAte_Noire_Angers_2.jpg)
- Sémhur, *Maison, 25 rue Toussaint* et *Temple protestant*, CC BY-SA 4.0. [Maison](https://commons.wikimedia.org/wiki/File:Maison,_25_rue_Toussaint_-_Angers_-_20110119.jpg) · [Temple](https://commons.wikimedia.org/wiki/File:Temple_protestant_-_Angers_-_20110119.jpg)
