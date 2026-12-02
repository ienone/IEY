use super::*;
use std::collections::BTreeMap;

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct PlaylistCategory {
    pub group: String,
    pub name: String,
    pub hot: bool,
    pub featured: bool,
}

#[derive(Deserialize)]
struct Catalogue {
    categories: BTreeMap<u32, String>,
    sub: Vec<Tag>,
}

#[derive(Deserialize)]
struct Tag {
    category: u32,
    name: String,
    #[serde(default)]
    hot: bool,
}

#[derive(Clone, Debug, Deserialize)]
pub struct PlaylistPage {
    #[serde(rename = "playlists")]
    pub items: Vec<PlaylistSummary>,
    pub more: bool,
    #[serde(rename = "lasttime")]
    pub before: Option<u64>,
}

impl IeyCore {
    pub async fn playlist_categories(&self) -> Result<Vec<PlaylistCategory>> {
        let (epoch, query) = self.snapshot()?;
        let mut catalogue: Catalogue =
            decode(self.response(epoch, self.client.playlist_catlist(&query).await)?)?;
        let mut featured =
            self.response(epoch, self.client.playlist_highquality_tags(&query).await)?;
        let featured: std::collections::HashSet<String> =
            decode::<Vec<Tag>>(featured["tags"].take())?
                .into_iter()
                .map(|tag| tag.name)
                .collect();
        catalogue.sub.sort_by_key(|tag| tag.category);
        Ok(catalogue
            .sub
            .into_iter()
            .filter_map(|tag| {
                let group = catalogue.categories.get(&tag.category)?;
                Some(PlaylistCategory {
                    group: group.clone(),
                    featured: featured.contains(&tag.name),
                    name: tag.name,
                    hot: tag.hot,
                })
            })
            .collect())
    }

    pub async fn browse_playlists(
        &self,
        category: &str,
        featured: bool,
        offset: u32,
        before: u64,
        limit: u32,
    ) -> Result<PlaylistPage> {
        let (epoch, query) = self.snapshot()?;
        let query = query
            .param("cat", category)
            .param("limit", &limit.to_string());
        let response = if featured {
            self.client
                .top_playlist_highquality(&query.param("before", &before.to_string()))
                .await
        } else {
            self.client
                .top_playlist(&query.param("offset", &offset.to_string()))
                .await
        };
        let page: PlaylistPage = decode(self.response(epoch, response)?)?;
        if featured
            && page.more
            && !page
                .before
                .is_some_and(|next| next > 0 && (before == 0 || next < before))
        {
            return Err(invalid(
                "featured playlists returned a non-advancing cursor",
            ));
        }
        Ok(page)
    }
}
