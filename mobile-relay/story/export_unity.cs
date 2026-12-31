// Généré par Atelier. Lit Resources/story.json :
//   Atelier.Story story = Atelier.Story.Load();
//   Atelier.Scene scene = story.First;
//   Atelier.Scene next = story.Next(scene.choices[0]);   // null : cette scène reste à écrire
using System;
using System.Collections.Generic;
using UnityEngine;

namespace Atelier
{
    [Serializable]
    public class Story
    {
        public int version;
        public string title;
        public string pitch;
        public string format;
        public string start;
        public bool complete;
        public List<Element> elements = new List<Element>();
        public List<Scene> scenes = new List<Scene>();
        public List<Sheet> sheets = new List<Sheet>();
        public List<string> left = new List<string>();

        public Scene First => Find(start);

        public Scene Find(string id) => string.IsNullOrEmpty(id) ? null : scenes.Find(scene => scene.id == id);

        public Scene Next(Choice choice) => Find(choice.toId);

        /// <summary>Sa fiche ; null si le lieu de la scène n'en a pas.</summary>
        public Sheet PlaceOf(Scene scene) => FindSheet(scene.placeSheet);

        public List<Sheet> CharactersOf(Scene scene) => scene.whoSheets.ConvertAll(FindSheet);

        public Sheet FindSheet(string id) => string.IsNullOrEmpty(id) ? null : sheets.Find(sheet => sheet.id == id);

        public static Story Load(string resource = "story")
        {
            TextAsset file = Resources.Load<TextAsset>(resource);
            if (file == null) throw new InvalidOperationException("Resources/" + resource + ".json introuvable");
            return JsonUtility.FromJson<Story>(file.text);
        }
    }

    /// <summary>kind : core, character, place, rule, decision ou gap.</summary>
    [Serializable]
    public class Element
    {
        public string kind;
        public string title;
        public string content;
        public bool certain;
        public bool fromAgent;
    }

    /// <summary>À quoi ressemble un lieu ou un personnage, pour toutes ses scènes. kind : rules, place, character, enemy ou boss ; une case vide n'a pas été remplie.</summary>
    [Serializable]
    public class Sheet
    {
        public string id;
        public string kind;
        public string title;
        public List<string> names = new List<string>();   // ses autres noms dans les scènes
        // Un lieu.
        public string size;
        public string materials;
        public string light;
        public string traces;    // ce qui raconte le lieu
        public string far;       // ce qu'on voit au loin
        public string weather;
        public string sounds;
        public string layout;    // plan du lieu
        public string effect;    // ce que le lieu fait au joueur
        // Les règles du jeu.
        public string death;     // ce que coûte la mort
        public string kept;
        public string harder;
        public string runs;      // ce qui change d'une partie à l'autre
        public string win;
        public string controls;
        public string limits;    // ce que le héros peut, et ne fait jamais
        public string crude;
        public string pickups;
        public string gauge;
        public string replay;
        public string messages;
        // Un ennemi ou un boss (moves : voir plus bas).
        public string look;
        public string behaviour;
        public string attacks;
        public string hurt;
        public string weak;
        public string count;
        public string dies;      // sa mort
        public string lair;      // son lieu
        public string phases;
        public string arena;
        public string finish;
        // Un personnage.
        public string body;      // corps et âge
        public string face;
        public string outfit;
        public string moves;     // façon de bouger
        public string voice;
        public string wants;
        public string hides;     // ce qu'il cache
        public string speech;    // façon de parler
    }

    [Serializable]
    public class Scene
    {
        public string id;
        public string title;
        public string summary;
        public string place;
        public List<string> who = new List<string>();
        public string placeSheet;   // id de la fiche du lieu
        public List<string> whoSheets = new List<string>();
        public string wants;
        public string changes;
        public int act;
        public string sequence;
        public string notes;
        // La description ; vide si la scène n'est pas encore décrite.
        public string opening;   // ce qui se passe avant
        public string trigger;   // ce qui déclenche la scène
        public string shifts;    // ce qui change dans le décor
        public string mood;      // ambiance
        public string setting;   // décor
        public string play;      // ce que fait le joueur
        public string outfits;   // tenues
        public string props;     // objets et outils
        public string weapons;   // armes
        public string sounds;    // sons
        public bool isEnding;
        public List<Choice> choices = new List<Choice>();
    }

    [Serializable]
    public class Choice
    {
        public string label;
        public string toId;
        public string toTitle;
    }
}
