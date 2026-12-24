#!/bin/bash
# Fetches photos of real places and people for SamplePhotosTest. They belong to others, so they are not kept here.
set -euo pipefail
out="$(dirname "$0")/../app/src/androidTest/assets/samples"
mkdir -p "$out"

fetch() { curl -sSfL --retry 4 --retry-all-errors -o "$out/$1.jpg" "https://raw.githubusercontent.com/$2"; }

places=calda/desktop-wallpapers/57879d4f4ada2993b1a7f61d15bc242a6a04374b/Desktop%20Wallpapers
fetch empty_ruins "$places/Athens%20I.jpg"
fetch empty_forest "$places/Congaree.jpeg"
fetch empty_garden_by_the_sea "$places/Hilo.jpeg"
fetch empty_sunset "$places/Kamole%20Park%20I.jpg"
fetch empty_shore "$places/Kona.jpeg"
fetch empty_mountain "$places/Kotor%20I.jpeg"
fetch empty_coast "$places/Lanikai%20Pillbox.jpeg"
fetch empty_beach "$places/Maya%20Bay.jpeg"

# From the COCO data set.
people=CMU-Perceptual-Computing-Lab/openpose/5c5d96523ef917bd30301245fdc8343937cae48d/examples/media/COCO_val2014_000000000
fetch person_kitchen "${people}294.jpg"
fetch person_phone "${people}395.jpg"
fetch person_suit "${people}459.jpg"
fetch group_sofa "${people}536.jpg"
fetch other_living_room "${people}241.jpg"
fetch other_kitchen "${people}338.jpg"
fetch empty_square_with_a_crowd "${people}257.jpg"
fetch other_child "${people}474.jpg"
fetch other_night "${people}589.jpg"
